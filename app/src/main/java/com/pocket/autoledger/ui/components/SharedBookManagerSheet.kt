package com.pocket.autoledger.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocket.autoledger.data.db.LedgerBookEntity
import com.pocket.autoledger.sync.WebDavSyncTransport
import com.pocket.autoledger.ui.MainViewModel
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassCardSolid
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BookSheetMode {
    LIST,
    CREATE_WIZARD,
    JOIN,
    EDIT
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SharedBookManagerSheet(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val books by viewModel.ledgerBooks.collectAsStateWithLifecycle()
    val activeBook by viewModel.activeBook.collectAsStateWithLifecycle()
    val syncingBookIds by viewModel.syncingBookIds.collectAsStateWithLifecycle()
    val isMutating by viewModel.isMutatingBook.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTestingWebDav.collectAsStateWithLifecycle()

    var mode by remember { mutableStateOf(BookSheetMode.LIST) }
    var editingBook by remember { mutableStateOf<LedgerBookEntity?>(null) }
    var pendingDeleteBook by remember { mutableStateOf<LedgerBookEntity?>(null) }
    var pendingDeleteHasUnsynced by remember { mutableStateOf(false) }

    // 3-Step Guided Wizard states (1 =起名, 2 =引导注册并绑定坚果云, 3 =完成并分享口令)
    var wizardStep by remember { mutableIntStateOf(1) }
    var createName by remember { mutableStateOf("情侣日常") }
    var createNickname by remember { mutableStateOf("") }
    var createUrl by remember { mutableStateOf(WebDavSyncTransport.JIANGUOYUN_BASE_URL) }
    var createUsername by remember { mutableStateOf("") }
    var createPassword by remember { mutableStateOf("") }
    var showCustomWebDavUrl by remember { mutableStateOf(false) }
    var wizardErrorMsg by remember { mutableStateOf<String?>(null) }
    var createdBookForShare by remember { mutableStateOf<LedgerBookEntity?>(null) }
    var createdInviteMessage by remember { mutableStateOf<String?>(null) }

    // Join form states
    var joinInviteText by remember { mutableStateOf("") }
    var joinNickname by remember { mutableStateOf("") }
    var joinErrorMsg by remember { mutableStateOf<String?>(null) }
    var detectedClipboardInvite by remember { mutableStateOf<String?>(null) }

    // Edit form states
    var editName by remember { mutableStateOf("") }
    var editNickname by remember { mutableStateOf("") }
    var editUrl by remember { mutableStateOf("") }
    var editUsername by remember { mutableStateOf("") }
    var editPassword by remember { mutableStateOf("") }

    val syncTimeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }

    LaunchedEffect(mode) {
        if (mode == BookSheetMode.JOIN) {
            val clip = readClipboardText(context)
            detectedClipboardInvite = if (clip.contains("harvestbill-share://v1/")) clip else null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = GlassCanvasBg
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (mode) {
                    BookSheetMode.LIST -> {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "账本与多人共享",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkPrimary
                            )
                            Text(
                                text = "3 步引导创建共享账本，伙伴无需注册直接粘贴口令加入",
                                fontSize = 11.5.sp,
                                color = InkSecondary
                            )
                        }

                        // Primary actions: Guided Create / 1-Tap Join
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    wizardStep = 1
                                    wizardErrorMsg = null
                                    showCustomWebDavUrl = false
                                    createUrl = WebDavSyncTransport.JIANGUOYUN_BASE_URL
                                    createdBookForShare = null
                                    createdInviteMessage = null
                                    mode = BookSheetMode.CREATE_WIZARD
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("新建共享账本", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = {
                                    joinInviteText = ""
                                    joinErrorMsg = null
                                    mode = BookSheetMode.JOIN
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, GlassPrimary.copy(alpha = 0.5f)),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Key, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("口令加入", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = GlassPrimary)
                            }
                        }

                        val displayBooks = remember(books) {
                            if (books.any { it.bookId == LedgerBookEntity.PERSONAL_BOOK_ID }) books
                            else listOf(LedgerBookEntity.personalDefault()) + books
                        }

                        displayBooks.forEach { book ->
                            val isSelected = book.bookId == activeBook.bookId
                            BookListCard(
                                book = book,
                                isSelected = isSelected,
                                isSyncing = book.bookId in syncingBookIds,
                                syncTimeFmt = syncTimeFmt,
                                onSelect = {
                                    viewModel.selectLedgerBook(book.bookId) {
                                        onDismiss()
                                    }
                                },
                                onSyncNow = { viewModel.syncSharedBook(book.bookId, silent = false) },
                                onCopyInvite = {
                                    viewModel.buildSharedInviteMessage(book.bookId) { res ->
                                        res.onSuccess { msg ->
                                            copySensitiveToClipboard(context, "丰收账本共享口令", msg)
                                            viewModel.postToast("邀请口令已复制，发给微信伙伴粘贴即可加入")
                                        }.onFailure { err ->
                                            viewModel.postToast("生成口令失败：${err.message ?: "请检查配置"}")
                                        }
                                    }
                                },
                                onEdit = {
                                    editingBook = book
                                    editName = book.name
                                    editNickname = book.memberNickname
                                    editUrl = book.webdavUrl
                                    editUsername = book.webdavUsername
                                    editPassword = ""
                                    mode = BookSheetMode.EDIT
                                },
                                onDelete = {
                                    pendingDeleteHasUnsynced = false
                                    pendingDeleteBook = book
                                    viewModel.checkBookHasUnsyncedChanges(book.bookId) { dirty ->
                                        if (pendingDeleteBook?.bookId == book.bookId) {
                                            pendingDeleteHasUnsynced = dirty
                                        }
                                    }
                                }
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = GlassCardBg,
                            border = BorderStroke(0.9.dp, GlassCardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = GlassPrimary,
                                    modifier = Modifier.size(16.dp).padding(top = 2.dp)
                                )
                                Text(
                                    text = "端到端 AES-256-GCM 加密：所有共享账单先在本机加密压缩，再按设备分片存入你自己的免费坚果云空间，互不覆盖，不经任何第三方服务器。",
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = InkSecondary
                                )
                            }
                        }
                    }

                    BookSheetMode.CREATE_WIZARD -> {
                        SheetSubHeader(
                            title = when (wizardStep) {
                                1 -> "新建共享账本 · 第 1/3 步"
                                2 -> "绑定免费坚果云 · 第 2/3 步"
                                else -> "创建成功 · 邀请伙伴"
                            },
                            onBack = {
                                when (wizardStep) {
                                    2 -> wizardStep = 1
                                    else -> mode = BookSheetMode.LIST
                                }
                            }
                        )

                        WizardStepIndicator(currentStep = wizardStep)

                        when (wizardStep) {
                            // ===== STEP 1: 起名与昵称（零技术门槛） =====
                            1 -> {
                                Text(
                                    text = "先给你们的共享账本起个名字，并设置你的成员昵称（用于账单署名和 AA 结算）。",
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = InkSecondary
                                )

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("情侣日常", "家庭账本", "室友合租", "旅行AA").forEach { preset ->
                                        FilterChip(
                                            selected = createName == preset,
                                            onClick = { createName = preset },
                                            label = { Text(preset, fontSize = 12.sp) }
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = createName,
                                    onValueChange = { createName = it },
                                    label = { Text("共享账本名称") },
                                    placeholder = { Text("例如：情侣日常 / 家庭开支") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = createNickname,
                                    onValueChange = { createNickname = it },
                                    label = { Text("我的成员昵称") },
                                    placeholder = { Text("例如：小王（可留空，默认「我」）") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = GlassPrimarySoft,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "说明：只需由创建人花 1 分钟绑定一次免费坚果云，之后复制口令发微信，另一半 / 室友无需注册网盘，粘贴口令即可直接一起记账。",
                                        fontSize = 11.5.sp,
                                        lineHeight = 17.sp,
                                        color = GlassPrimary,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }

                                Button(
                                    enabled = createName.isNotBlank(),
                                    onClick = {
                                        wizardErrorMsg = null
                                        wizardStep = 2
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Text("下一步：绑定免费坚果云", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(17.dp))
                                }
                            }

                            // ===== STEP 2: 手把手引导注册坚果云 + 获取应用密码 + 2 个输入框搞定 =====
                            2 -> {
                                // Guided 2-card walkthrough for Jianguoyun registration & app password
                                Card(
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = GlassCardSolid),
                                    border = BorderStroke(1.dp, GlassCardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "跟着这 2 步拿到坚果云「应用密码」（完全免费）",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = InkPrimary
                                        )

                                        // Mini-step A: Sign up & download client (Jianguoyun moved WebDAV app creation into client!)
                                        GuidedMiniStepRow(
                                            stepNum = "1",
                                            title = "免费注册并安装坚果云客户端",
                                            desc = "坚果云网页版已移除「添加应用密码」按钮，需在手机 App 或电脑客户端里生成密码（免费版即可，仅用来存放加密账单文件）。"
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { openExternalUrl(context, WebDavSyncTransport.JIANGUOYUN_SIGNUP_URL) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("去免费注册", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                                                }
                                                Button(
                                                    onClick = { openExternalUrl(context, WebDavSyncTransport.JIANGUOYUN_DOWNLOAD_URL) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("下载客户端", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                                                }
                                            }
                                        }

                                        HorizontalDivider(color = GlassStrokeSoft)

                                        // Mini-step B: Generate App Password in client
                                        GuidedMiniStepRow(
                                            stepNum = "2",
                                            title = "客户端「设置 → 第三方应用管理 → 添加应用」",
                                            desc = "电脑版点左下角六边形齿轮「设置」，手机版进「我的/设置」。名称填 HarvestBill 后生成 16 位应用密码并复制（注意不是登录密码）。日后想取消共享，删掉这条密码即可立即撤销。"
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = GlassPrimarySoft,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable {
                                                        copySensitiveToClipboard(context, "应用名称", "HarvestBill")
                                                        viewModel.postToast("已复制应用名「HarvestBill」，去坚果云粘贴即可")
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(13.dp))
                                                    Text(
                                                        text = "点此复制应用名：HarvestBill",
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = GlassPrimary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Only 2 clean inputs visible by default!
                                OutlinedTextField(
                                    value = createUsername,
                                    onValueChange = {
                                        createUsername = it
                                        wizardErrorMsg = null
                                    },
                                    label = { Text("坚果云注册邮箱") },
                                    placeholder = { Text("例如：yourname@qq.com") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                OutlinedTextField(
                                    value = createPassword,
                                    onValueChange = {
                                        createPassword = it
                                        wizardErrorMsg = null
                                    },
                                    label = { Text("刚复制的 16 位应用密码") },
                                    placeholder = { Text("注意不是坚果云登录密码") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            val clip = readClipboardText(context)
                                            if (clip.isNotBlank()) {
                                                createPassword = clip
                                                wizardErrorMsg = null
                                            } else {
                                                viewModel.postToast("剪贴板为空")
                                            }
                                        }) {
                                            Icon(Icons.Rounded.ContentPaste, contentDescription = "粘贴应用密码", tint = GlassPrimary)
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // Collapsible advanced WebDAV URL (hidden by default so beginners never see scary URLs!)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { showCustomWebDavUrl = !showCustomWebDavUrl }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "高级选项：使用其他 WebDAV 网盘（NAS / Nextcloud）",
                                        fontSize = 11.5.sp,
                                        color = InkSecondary
                                    )
                                    Icon(
                                        imageVector = if (showCustomWebDavUrl) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = InkSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                AnimatedVisibility(visible = showCustomWebDavUrl) {
                                    OutlinedTextField(
                                        value = createUrl,
                                        onValueChange = {
                                            createUrl = it
                                            wizardErrorMsg = null
                                        },
                                        label = { Text("自定义 WebDAV 地址（仅限 HTTPS）") },
                                        placeholder = { Text(WebDavSyncTransport.JIANGUOYUN_BASE_URL) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                wizardErrorMsg?.let { err ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xFFFEF2F2),
                                        border = BorderStroke(0.8.dp, Color(0xFFFECACA)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = err,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            color = ExpenseRed,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                        )
                                    }
                                }

                                // Single clear CTA: validates connection + creates directory + creates shared book in 1 tap!
                                Button(
                                    enabled = !isMutating && !isTesting && createUsername.isNotBlank() && createPassword.isNotBlank(),
                                    onClick = {
                                        wizardErrorMsg = null
                                        val finalUrl = createUrl.trim().ifBlank { WebDavSyncTransport.JIANGUOYUN_BASE_URL }
                                        viewModel.createSharedWebDavBook(
                                            bookName = createName,
                                            memberNickname = createNickname,
                                            webdavUrl = finalUrl,
                                            webdavUsername = createUsername,
                                            webdavPassword = createPassword
                                        ) { res ->
                                            res.onSuccess { created ->
                                                createPassword = ""
                                                createdBookForShare = created
                                                viewModel.buildSharedInviteMessage(created.bookId) { invRes ->
                                                    createdInviteMessage = invRes.getOrNull()
                                                    wizardStep = 3
                                                }
                                            }.onFailure { err ->
                                                wizardErrorMsg = err.message ?: "连接失败，请核对邮箱和应用密码"
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    if (isMutating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Color.White
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("正在验证网盘并创建…", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    } else {
                                        Text("验证并一键创建共享账本", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }

                            // ===== STEP 3: 创建成功，直接分享给微信伙伴 =====
                            else -> {
                                val created = createdBookForShare
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = Color(0xFFECFDF5),
                                    border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = IncomeGreen,
                                            modifier = Modifier.size(28.dp)
                                        )
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "共享账本「${created?.name ?: createName}」已创建成功",
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF065F46)
                                            )
                                            Text(
                                                text = "把下方口令发给微信伙伴，对方无需注册坚果云，复制后打开 App 点「口令加入」即可一起记账。",
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.sp,
                                                color = Color(0xFF047857)
                                            )
                                        }
                                    }
                                }

                                val inviteMsg = createdInviteMessage
                                if (!inviteMsg.isNullOrBlank()) {
                                    Button(
                                        onClick = {
                                            copySensitiveToClipboard(context, "丰收账本共享口令", inviteMsg)
                                            viewModel.postToast("邀请口令已复制，去微信粘贴发送即可")
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                        modifier = Modifier.fillMaxWidth().height(48.dp)
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("一键复制邀请口令", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    }

                                    OutlinedButton(
                                        onClick = { shareInviteText(context, inviteMsg) },
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, GlassPrimary.copy(alpha = 0.5f)),
                                        modifier = Modifier.fillMaxWidth().height(46.dp)
                                    ) {
                                        Icon(Icons.Rounded.Share, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("直接分享到微信 / QQ", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = GlassPrimary)
                                    }
                                }

                                TextButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("完成并开始记账", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                                }
                            }
                        }
                    }

                    BookSheetMode.JOIN -> {
                        SheetSubHeader(
                            title = "通过邀请口令加入",
                            onBack = { mode = BookSheetMode.LIST }
                        )

                        Text(
                            text = "无需注册坚果云！直接粘贴对方发来的整段微信消息或口令，系统会自动识别并拉取账单。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = InkSecondary
                        )

                        detectedClipboardInvite?.let { clipInvite ->
                            if (joinInviteText.isBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFECFDF5),
                                    border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { joinInviteText = clipInvite }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = IncomeGreen, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = "已检测到剪贴板里的共享账本口令，点此一键填入",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF047857)
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = joinNickname,
                            onValueChange = { joinNickname = it },
                            label = { Text("我的成员昵称") },
                            placeholder = { Text("例如：小美") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = joinInviteText,
                            onValueChange = {
                                joinInviteText = it
                                joinErrorMsg = null
                            },
                            label = { Text("邀请口令") },
                            placeholder = { Text("粘贴 harvestbill-share://v1/... 或完整微信消息") },
                            minLines = 3,
                            maxLines = 5,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        joinErrorMsg?.let { err ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFFEF2F2),
                                border = BorderStroke(0.8.dp, Color(0xFFFECACA)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = err,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = ExpenseRed,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val pasted = readClipboardText(context)
                                    if (pasted.isNotBlank()) {
                                        joinInviteText = pasted
                                        joinErrorMsg = null
                                    } else {
                                        joinErrorMsg = "剪贴板为空，请先复制对方发来的邀请口令"
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("粘贴剪贴板", fontSize = 13.sp)
                            }

                            Button(
                                enabled = !isMutating && joinInviteText.isNotBlank(),
                                onClick = {
                                    joinErrorMsg = null
                                    viewModel.joinSharedBookByInvite(
                                        rawInviteText = joinInviteText,
                                        memberNickname = joinNickname
                                    ) { res ->
                                        res.onSuccess {
                                            joinInviteText = ""
                                            onDismiss()
                                        }.onFailure { err ->
                                            joinErrorMsg = err.message ?: "口令无效或网络异常，请确认复制完整"
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                modifier = Modifier.weight(1.3f)
                            ) {
                                if (isMutating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text("加入并立即同步", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    BookSheetMode.EDIT -> {
                        val target = editingBook
                        SheetSubHeader(
                            title = "编辑共享账本",
                            onBack = { mode = BookSheetMode.LIST }
                        )
                        if (target != null) {
                            OutlinedTextField(
                                value = editName,
                                onValueChange = { editName = it },
                                label = { Text("账本名称") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = editNickname,
                                onValueChange = { editNickname = it },
                                label = { Text("我的成员昵称") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = editUrl,
                                onValueChange = { editUrl = it },
                                label = { Text("WebDAV 地址") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = editUsername,
                                onValueChange = { editUsername = it },
                                label = { Text("WebDAV 账号") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = editPassword,
                                onValueChange = { editPassword = it },
                                label = { Text("新应用密码（留空则保持不变）") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                enabled = !isMutating && editName.isNotBlank(),
                                onClick = {
                                    viewModel.updateSharedBookProfile(
                                        bookId = target.bookId,
                                        newName = editName,
                                        newNickname = editNickname,
                                        newWebdavUrl = editUrl,
                                        newUsername = editUsername,
                                        newPassword = editPassword.takeIf { it.isNotBlank() }
                                    ) { res ->
                                        if (res.isSuccess) {
                                            mode = BookSheetMode.LIST
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GlassPrimary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isMutating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text("保存修改", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteBook?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isMutating) pendingDeleteBook = null },
            title = { Text("退出共享账本「${target.name}」？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = if (pendingDeleteHasUnsynced) {
                        "检测到本机仍有尚未上传至网盘的记账改动！建议先点击「先同步再退出」以免丢失本地新增/修改记录；若直接退出，本机未上传改动将被清除。"
                    } else {
                        "将移除本机上该共享账本及本地流水，不会删除网盘中其他成员已同步的记录。之后如需重新加入，可再次使用邀请口令。"
                    },
                    fontSize = 13.sp,
                    color = if (pendingDeleteHasUnsynced) ExpenseRed else InkSecondary
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (pendingDeleteHasUnsynced) {
                        TextButton(
                            enabled = !isMutating,
                            onClick = {
                                viewModel.syncThenDeleteSharedBook(target.bookId) { res ->
                                    if (res.isSuccess) pendingDeleteBook = null
                                }
                            }
                        ) {
                            Text("先同步再退出", color = GlassPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(
                        enabled = !isMutating,
                        onClick = {
                            viewModel.deleteSharedBook(target.bookId)
                            pendingDeleteBook = null
                        }
                    ) {
                        Text(
                            if (pendingDeleteHasUnsynced) "放弃改动并退出" else "确认退出",
                            color = ExpenseRed,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !isMutating, onClick = { pendingDeleteBook = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun WizardStepIndicator(currentStep: Int) {
    val steps = listOf("1 起名", "2 绑坚果云", "3 发口令")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        steps.forEachIndexed { idx, label ->
            val step = idx + 1
            val active = step == currentStep
            val done = step < currentStep
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = when {
                    active -> GlassPrimary
                    done -> Color(0xFFECFDF5)
                    else -> Color(0xFFF1F5F9)
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label,
                    fontSize = 11.5.sp,
                    fontWeight = if (active || done) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        active -> Color.White
                        done -> Color(0xFF047857)
                        else -> InkSecondary
                    },
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun GuidedMiniStepRow(
    stepNum: String,
    title: String,
    desc: String,
    content: @Composable () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(GlassPrimary),
            contentAlignment = Alignment.Center
        ) {
            Text(stepNum, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = InkPrimary)
            Text(desc, fontSize = 11.5.sp, lineHeight = 16.sp, color = InkSecondary)
            content()
        }
    }
}

@Composable
private fun SheetSubHeader(
    title: String,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = InkPrimary)
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = InkPrimary
        )
    }
}

@Composable
private fun BookListCard(
    book: LedgerBookEntity,
    isSelected: Boolean,
    isSyncing: Boolean,
    syncTimeFmt: SimpleDateFormat,
    onSelect: () -> Unit,
    onSyncNow: () -> Unit,
    onCopyInvite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = if (isSelected) GlassCardSolid else GlassCardBg),
        border = BorderStroke(
            width = if (isSelected) 1.4.dp else 0.9.dp,
            color = if (isSelected) GlassPrimary else GlassCardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (book.isShared) GlassPrimarySoft else Color(0xFFF1F5F9)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (book.isShared) Icons.Rounded.Group else Icons.Rounded.Person,
                        contentDescription = null,
                        tint = if (book.isShared) GlassPrimary else InkPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = book.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (book.isShared) Color(0xFFECFDF5) else Color(0xFFF1F5F9)
                        ) {
                            Text(
                                text = if (book.isShared) "加密共享" else "本地个人",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (book.isShared) Color(0xFF047857) else InkSecondary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    val subtitle = if (book.isShared) {
                        val nick = book.memberNickname.ifBlank { "我" }
                        val timePart = if (book.lastSyncAt > 0L) {
                            " · 同步 ${syncTimeFmt.format(Date(book.lastSyncAt))}"
                        } else {
                            " · 尚未同步"
                        }
                        "我的昵称：$nick$timePart"
                    } else {
                        "仅存本机，自动无感记账默认归入此账本"
                    }
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (book.isShared && book.lastSyncStatus.isNotBlank()) {
                        Text(
                            text = book.lastSyncStatus,
                            fontSize = 11.sp,
                            color = if (book.lastSyncStatus.startsWith("同步失败")) ExpenseRed else IncomeGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (isSelected) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "当前账本",
                        tint = GlassPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            if (book.isShared) {
                HorizontalDivider(color = GlassStrokeSoft)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmallActionChip(
                        icon = if (isSyncing) Icons.Rounded.CloudDone else Icons.Rounded.Sync,
                        label = if (isSyncing) "同步中…" else "立即同步",
                        tint = GlassPrimary,
                        enabled = !isSyncing,
                        onClick = onSyncNow,
                        modifier = Modifier.weight(1f)
                    )
                    SmallActionChip(
                        icon = Icons.Rounded.ContentCopy,
                        label = "邀请口令",
                        tint = Color(0xFF047857),
                        enabled = true,
                        onClick = onCopyInvite,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = InkSecondary, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "退出", tint = ExpenseRed, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = tint.copy(alpha = 0.10f),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
        }
    }
}

private fun copySensitiveToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}

private fun readClipboardText(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    val clip = cm.primaryClip ?: return ""
    if (clip.itemCount <= 0) return ""
    return clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
}

private fun shareInviteText(context: Context, message: String) {
    runCatching {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(sendIntent, "分享共享账本口令").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
