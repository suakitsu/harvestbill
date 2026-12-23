import SwiftUI

struct QuickRecordSheet: View {
    @Environment(\.dismiss) private var dismiss

    let initialTx: BillTransaction?
    let targetBookLabel: String?
    let onSave: (Int64, TransactionType, String, String, PaymentChannel, String, Int64) -> Void
    let onDelete: (() -> Void)?

    @State private var type: TransactionType
    @State private var amountText: String
    @State private var categoryName: String
    @State private var merchant: String
    @State private var note: String
    @State private var channel: PaymentChannel
    @State private var date: Date

    init(
        initialTx: BillTransaction?,
        targetBookLabel: String?,
        onSave: @escaping (Int64, TransactionType, String, String, PaymentChannel, String, Int64) -> Void,
        onDelete: (() -> Void)?
    ) {
        self.initialTx = initialTx
        self.targetBookLabel = targetBookLabel
        self.onSave = onSave
        self.onDelete = onDelete
        let t = initialTx.map { TransactionType.fromName($0.type) } ?? .EXPENSE
        _type = State(initialValue: t)
        _amountText = State(initialValue: initialTx.map { MoneyFormat.centsToYuanString($0.amountCents) } ?? "")
        _categoryName = State(initialValue: initialTx?.categoryName ?? CategoryPreset.defaults.first { $0.type == t }?.name ?? "餐饮美食")
        _merchant = State(initialValue: initialTx?.merchant ?? "")
        _note = State(initialValue: initialTx?.note ?? "")
        _channel = State(initialValue: initialTx.map { PaymentChannel.fromName($0.paymentChannel) } ?? .WECHAT)
        _date = State(initialValue: initialTx.map { Date(timeIntervalSince1970: Double($0.timestampMs) / 1000.0) } ?? Date())
    }

    private var presetsForType: [CategoryPreset] {
        CategoryPreset.defaults.filter { $0.type == type }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    if initialTx == nil, let label = targetBookLabel, !label.isEmpty {
                        HStack(spacing: 6) {
                            Image(systemName: "person.2.fill").font(.caption)
                            Text("本次记账将同步至共享账本：\(label)").font(.caption.weight(.semibold))
                        }
                        .foregroundStyle(GlassTheme.primary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(GlassTheme.primarySoft, in: RoundedRectangle(cornerRadius: 12))
                    }

                    Picker("类型", selection: $type) {
                        ForEach(TransactionType.allCases) { t in Text(t.label).tag(t) }
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: type) { _, newType in
                        if !CategoryPreset.defaults.contains(where: { $0.type == newType && $0.name == categoryName }) {
                            categoryName = CategoryPreset.defaults.first { $0.type == newType }?.name ?? ""
                        }
                    }

                    // Amount box
                    HStack {
                        Text(categoryName).font(.subheadline.weight(.semibold)).foregroundStyle(GlassTheme.primary)
                        Spacer()
                        Text("¥").font(.title2.bold()).foregroundStyle(GlassTheme.inkSecondary)
                        TextField("0.00", text: $amountText)
                            .keyboardType(.decimalPad)
                            .multilineTextAlignment(.trailing)
                            .font(.system(size: 30, weight: .bold, design: .rounded))
                            .frame(maxWidth: 180)
                    }
                    .padding(14)
                    .glassCard(cornerRadius: 18)

                    // Category grid
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 4), spacing: 8) {
                        ForEach(presetsForType) { preset in
                            let selected = preset.name == categoryName
                            Button { categoryName = preset.name } label: {
                                VStack(spacing: 5) {
                                    Image(systemName: preset.symbolName)
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(selected ? .white : Color(hex: preset.colorHex))
                                        .frame(width: 34, height: 34)
                                        .background(selected ? GlassTheme.primary : Color(hex: preset.colorHex, alpha: 0.12), in: Circle())
                                    Text(preset.name)
                                        .font(.system(size: 10.5, weight: selected ? .bold : .medium))
                                        .foregroundStyle(selected ? GlassTheme.primary : GlassTheme.inkPrimary)
                                        .lineLimit(1)
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                                .background(selected ? GlassTheme.primarySoft : GlassTheme.cardSolid, in: RoundedRectangle(cornerRadius: 14))
                            }
                        }
                    }

                    VStack(spacing: 10) {
                        TextField("商户名（如瑞幸）", text: $merchant)
                            .padding(12)
                            .background(GlassTheme.cardSolid, in: RoundedRectangle(cornerRadius: 12))
                        TextField("备注（可选）", text: $note)
                            .padding(12)
                            .background(GlassTheme.cardSolid, in: RoundedRectangle(cornerRadius: 12))
                        DatePicker("记账时间", selection: $date, displayedComponents: [.date, .hourAndMinute])
                            .font(.subheadline)
                            .padding(.horizontal, 6)
                    }
                    .padding(12)
                    .glassCard(cornerRadius: 18)

                    // Channel pills
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach([PaymentChannel.WECHAT, .ALIPAY, .QQ, .MEITUAN, .JD, .TAOBAO, .DOUYIN, .BANK, .MANUAL], id: \.self) { ch in
                                let selected = ch == channel
                                Button { channel = ch } label: {
                                    Text(ch.shortLabel)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(selected ? .white : GlassTheme.inkSecondary)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 7)
                                        .background(selected ? GlassTheme.primary : GlassTheme.cardSolid, in: Capsule())
                                }
                            }
                        }
                    }

                    if let onDelete {
                        Button(role: .destructive) {
                            onDelete()
                            dismiss()
                        } label: {
                            Label("删除这笔账单", systemImage: "trash")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                        }
                    }
                }
                .padding(16)
            }
            .background(GlassTheme.canvasBg)
            .navigationTitle(initialTx == nil ? "记一笔" : "编辑账单")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        guard let cents = MoneyFormat.parseYuanToCents(amountText) else { return }
                        let tsMs = Int64(date.timeIntervalSince1970 * 1000)
                        onSave(cents, type, categoryName, merchant.trimmingCharacters(in: .whitespacesAndNewlines), channel, note.trimmingCharacters(in: .whitespacesAndNewlines), tsMs)
                        dismiss()
                    }
                    .fontWeight(.bold)
                    .disabled(MoneyFormat.parseYuanToCents(amountText) == nil)
                }
            }
        }
    }
}
