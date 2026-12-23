import Foundation

struct WebDavConfig {
    let baseUrl: String
    let username: String
    let password: String
}

struct WebDavHttpError: LocalizedError {
    let statusCode: Int
    let message: String
    var errorDescription: String? { message }
}

private final class NoRedirectDelegate: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        // Never forward Basic Authorization across redirects
        completionHandler(nil)
    }
}

final class WebDavSyncTransport {
    static let jianguoyunBaseUrl = "https://dav.jianguoyun.com/dav/"
    static let jianguoyunSignupUrl = "https://www.jianguoyun.com/d/signup"
    static let jianguoyunDownloadUrl = "https://www.jianguoyun.com/s/downloads"
    static let rootFolder = "HarvestBill_Shared"
    static let maxRemoteFileBytes = SharedSyncCrypto.maxEnvelopeBytes
    static let maxPropfindXmlBytes = 2 * 1024 * 1024

    private static let propfindBody = Data(
        """
        <?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getlastmodified/></d:prop></d:propfind>
        """.utf8
    )
    private static let hrefRegex = try! NSRegularExpression(
        pattern: #"<(?:[A-Za-z0-9_-]+:)?href[^>]*>([^<]+)</(?:[A-Za-z0-9_-]+:)?href>"#,
        options: [.caseInsensitive]
    )
    private static let safeDeviceFileRegex = try! NSRegularExpression(
        pattern: #"^device_[A-Za-z0-9_-]{4,64}\.hbenc$"#
    )
    private static let safeBookIdRegex = try! NSRegularExpression(
        pattern: #"^[A-Za-z0-9_-]{4,64}$"#
    )

    private let session: URLSession
    private let delegate = NoRedirectDelegate()

    init(session: URLSession? = nil) {
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.timeoutIntervalForRequest = 20
            cfg.timeoutIntervalForResource = 35
            self.session = URLSession(configuration: cfg, delegate: delegate, delegateQueue: nil)
        }
    }

    static func normalizeBaseUrl(_ raw: String) throws -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            throw WebDavHttpError(statusCode: 0, message: "请填写 WebDAV 地址")
        }
        let withSlash = trimmed.hasSuffix("/") ? trimmed : "\(trimmed)/"
        guard let url = URL(string: withSlash),
              url.scheme?.lowercased() == "https",
              let host = url.host, !host.isEmpty else {
            throw WebDavHttpError(statusCode: 0, message: "安全限制：WebDAV 地址必须以 https:// 开头")
        }
        return withSlash
    }

    static func isSameOrigin(_ urlA: String, _ urlB: String) -> Bool {
        guard let a = URL(string: urlA.trimmingCharacters(in: .whitespacesAndNewlines)),
              let b = URL(string: urlB.trimmingCharacters(in: .whitespacesAndNewlines)),
              let schemeA = a.scheme?.lowercased(), let schemeB = b.scheme?.lowercased(),
              let hostA = a.host?.lowercased(), let hostB = b.host?.lowercased() else {
            return false
        }
        let portA = a.port ?? (schemeA == "https" ? 443 : 80)
        let portB = b.port ?? (schemeB == "https" ? 443 : 80)
        return schemeA == schemeB && hostA == hostB && portA == portB
    }

    static func extractDeviceFileNames(from xml: String) -> [String] {
        let range = NSRange(xml.startIndex..<xml.endIndex, in: xml)
        var seen = Set<String>()
        var result: [String] = []
        for match in hrefRegex.matches(in: xml, options: [], range: range) {
            guard let r = Range(match.range(at: 1), in: xml) else { continue }
            var rawHref = String(xml[r]).trimmingCharacters(in: .whitespacesAndNewlines)
            while rawHref.hasSuffix("/") { rawHref.removeLast() }
            let decoded = rawHref.removingPercentEncoding ?? rawHref
            let baseName = decoded.split(separator: "/").last.map(String.init) ?? decoded
            let baseRange = NSRange(baseName.startIndex..<baseName.endIndex, in: baseName)
            if safeDeviceFileRegex.firstMatch(in: baseName, options: [], range: baseRange) != nil,
               seen.insert(baseName).inserted {
                result.append(baseName)
            }
        }
        return result
    }

    private func validateConfig(_ config: WebDavConfig) throws -> WebDavConfig {
        let baseUrl = try Self.normalizeBaseUrl(config.baseUrl)
        let user = config.username.trimmingCharacters(in: .whitespacesAndNewlines)
        let pass = config.password.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !user.isEmpty else { throw WebDavHttpError(statusCode: 0, message: "请填写坚果云注册邮箱") }
        guard !pass.isEmpty else { throw WebDavHttpError(statusCode: 0, message: "请填写坚果云应用密码") }
        return WebDavConfig(baseUrl: baseUrl, username: user, password: pass)
    }

    private func authHeader(_ config: WebDavConfig) -> String {
        let raw = Data("\(config.username):\(config.password)".utf8).base64EncodedString()
        return "Basic \(raw)"
    }

    private func friendlyError(_ code: Int, action: String) -> WebDavHttpError {
        let hint: String
        switch code {
        case 401: hint = "账号或应用密码错误（坚果云请在客户端「设置 -> 第三方应用管理」生成应用密码，而非登录密码）"
        case 403: hint = "网盘拒绝访问（403），请确认目录具备读写权限"
        case 404: hint = "目标路径不存在（404），请检查 WebDAV 地址是否以 /dav/ 结尾"
        case 409: hint = "上级目录尚未创建或路径冲突（409）"
        case 429, 503: hint = "网盘访问过于频繁（\(code)），请稍后再试"
        default: hint = "\(action)失败（HTTP \(code)）"
        }
        return WebDavHttpError(statusCode: code, message: hint)
    }

    private func perform(request: URLRequest, maxBytes: Int) async throws -> (Int, Data) {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw WebDavHttpError(statusCode: 0, message: "无效的网络响应")
        }
        guard data.count <= maxBytes else {
            throw WebDavHttpError(statusCode: http.statusCode, message: "远端数据超出大小上限")
        }
        return (http.statusCode, data)
    }

    private func rootDirUrl(_ valid: WebDavConfig) -> String { "\(valid.baseUrl)\(Self.rootFolder)/" }

    private func bookDirUrl(_ valid: WebDavConfig, bookId: String) throws -> String {
        let r = NSRange(bookId.startIndex..<bookId.endIndex, in: bookId)
        guard Self.safeBookIdRegex.firstMatch(in: bookId, options: [], range: r) != nil else {
            throw WebDavHttpError(statusCode: 0, message: "共享账本 ID 格式无效")
        }
        return "\(rootDirUrl(valid))\(bookId)/"
    }

    private func fileUrl(_ valid: WebDavConfig, bookId: String, fileName: String) throws -> String {
        let r = NSRange(fileName.startIndex..<fileName.endIndex, in: fileName)
        guard Self.safeDeviceFileRegex.firstMatch(in: fileName, options: [], range: r) != nil else {
            throw WebDavHttpError(statusCode: 0, message: "同步文件名无效")
        }
        return "\(try bookDirUrl(valid, bookId: bookId))\(fileName)"
    }

    func testConnection(_ config: WebDavConfig) async throws -> String {
        let valid = try validateConfig(config)
        guard let url = URL(string: valid.baseUrl) else {
            throw WebDavHttpError(statusCode: 0, message: "WebDAV 地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "PROPFIND"
        req.setValue(authHeader(valid), forHTTPHeaderField: "Authorization")
        req.setValue("0", forHTTPHeaderField: "Depth")
        req.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = Self.propfindBody
        let (code, _) = try await perform(request: req, maxBytes: Self.maxPropfindXmlBytes)
        guard (200...299).contains(code) || code == 207 else {
            throw friendlyError(code, action: "连接测试")
        }
        return "连接成功，WebDAV 可正常读写"
    }

    private func verifyDirectoryExists(_ valid: WebDavConfig, urlString: String) async -> Bool {
        guard let url = URL(string: urlString) else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "PROPFIND"
        req.setValue(authHeader(valid), forHTTPHeaderField: "Authorization")
        req.setValue("0", forHTTPHeaderField: "Depth")
        req.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = Self.propfindBody
        guard let (code, _) = try? await perform(request: req, maxBytes: Self.maxPropfindXmlBytes) else {
            return false
        }
        return (200...299).contains(code) || code == 207
    }

    private func mkcolIfMissing(_ valid: WebDavConfig, urlString: String) async throws {
        guard let url = URL(string: urlString) else {
            throw WebDavHttpError(statusCode: 0, message: "目录地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "MKCOL"
        req.setValue(authHeader(valid), forHTTPHeaderField: "Authorization")
        req.setValue("0", forHTTPHeaderField: "Content-Length")
        let (code, _) = try await perform(request: req, maxBytes: 256 * 1024)
        if (200...299).contains(code) { return }
        if code == 405 || code == 301 || code == 302 {
            if await verifyDirectoryExists(valid, urlString: urlString) { return }
        }
        throw friendlyError(code, action: "创建同步目录")
    }

    func ensureBookDirectory(_ config: WebDavConfig, bookId: String) async throws {
        let valid = try validateConfig(config)
        try await mkcolIfMissing(valid, urlString: rootDirUrl(valid))
        try await mkcolIfMissing(valid, urlString: try bookDirUrl(valid, bookId: bookId))
    }

    func listPeerFiles(_ config: WebDavConfig, bookId: String) async throws -> [String] {
        let valid = try validateConfig(config)
        guard let url = URL(string: try bookDirUrl(valid, bookId: bookId)) else {
            throw WebDavHttpError(statusCode: 0, message: "目录地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "PROPFIND"
        req.setValue(authHeader(valid), forHTTPHeaderField: "Authorization")
        req.setValue("1", forHTTPHeaderField: "Depth")
        req.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = Self.propfindBody
        let (code, data) = try await perform(request: req, maxBytes: Self.maxPropfindXmlBytes)
        if code == 404 { return [] }
        guard (200...299).contains(code) || code == 207 else {
            throw friendlyError(code, action: "读取同步目录")
        }
        let xml = String(data: data, encoding: .utf8) ?? ""
        return Self.extractDeviceFileNames(from: xml)
    }

    func downloadFile(_ config: WebDavConfig, bookId: String, fileName: String) async throws -> String? {
        let valid = try validateConfig(config)
        guard let url = URL(string: try fileUrl(valid, bookId: bookId, fileName: fileName)) else {
            throw WebDavHttpError(statusCode: 0, message: "文件地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue(authHeader(valid), forHTTPHeaderField: "Authorization")
        let (code, data) = try await perform(request: req, maxBytes: Self.maxRemoteFileBytes)
        if code == 404 { return nil }
        guard (200...299).contains(code) else {
            throw friendlyError(code, action: "下载同步数据")
        }
        return String(data: data, encoding: .utf8)
    }

    func uploadFile(_ config: WebDavConfig, bookId: String, fileName: String, content: String) async throws {
        let valid = try validateConfig(config)
        let bytes = Data(content.utf8)
        guard bytes.count <= Self.maxRemoteFileBytes else {
            throw WebDavHttpError(statusCode: 0, message: "同步数据超出 8 MB 上限，无法上传")
        }
        guard let url = URL(string: try fileUrl(valid, bookId: bookId, fileName: fileName)) else {
            throw WebDavHttpError(statusCode: 0, message: "文件地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "PUT"
        req.setValue(authHeader(valid), forHTTPHeaderField: "Authorization")
        req.setValue("text/plain; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = bytes
        let (code, _) = try await perform(request: req, maxBytes: 256 * 1024)
        guard (200...299).contains(code) else {
            throw friendlyError(code, action: "上传同步数据")
        }
    }
}
