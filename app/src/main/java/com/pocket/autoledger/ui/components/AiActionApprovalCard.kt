package com.pocket.autoledger.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.classifier.StewardActionKind
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.export.ExportFormat
import com.pocket.autoledger.ui.AssistantActionCard
import com.pocket.autoledger.ui.AssistantActionStatus
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCanvasBg
import com.pocket.autoledger.ui.theme.GlassCardBg
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.GlassStrokeSoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import com.pocket.autoledger.ui.theme.TransferSlate
import java.text.SimpleDateFormat
import java.util.Date

@Composable
fun AiActionApprovalCard(
    card: AssistantActionCard,
    dateFmt: SimpleDateFormat,
    onApprove: () -> Unit,
    onApproveAndAllowAll: () -> Unit,
    onReject: () -> Unit,
    onUndo: () -> Unit,
    onSaveExport: (filePath: String, fileName: String, format: ExportFormat) -> Unit,
    onShareExport: (filePath: String, format: ExportFormat) -> Unit
) {
    val isDelete = card.kind == StewardActionKind.DELETE_BILLS
    val isExport = card.kind == StewardActionKind.EXPORT_BILLS
    val isLargeBatchDelete = isDelete && card.targets.size > 3
val expanded = androidx.compose.runtime.remember(card.id) { androidx.compose.runtime.mutableStateOf(false) }
val visibleTargets = if (expanded.value) card.targets else card.targets.take(5)
val visibleAdds = if (expanded.value) card.billsToAdd else card.billsToAdd.take(5)
    val accentColor = when {
        card.status == AssistantActionStatus.REJECTED || card.status == AssistantActionStatus.UNDONE -> InkSecondary
        card.status == AssistantActionStatus.EXECUTED && !isExport -> IncomeGreen
        isDelete -> ExpenseRed
        card.kind == StewardActionKind.ADD_BILLS -> IncomeGreen
        else -> GlassPrimary
    }

    val containerBg = when {
        card.status == AssistantActionStatus.EXECUTED && !isExport -> Color(0xFFF0FDF4)
        card.status == AssistantActionStatus.REJECTED || card.status == AssistantActionStatus.UNDONE -> Color(0xFFF8FAFC)
        isDelete -> Color(0xFFFFF5F5)
        else -> GlassCardBg
    }

    val borderCol = when {
        card.status == AssistantActionStatus.EXECUTED && !isExport -> Color(0xFFBBF7D0)
        isDelete && card.status == AssistantActionStatus.PENDING -> ExpenseRed.copy(alpha = 0.32f)
        else -> GlassCardBorder
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = containerBg,
        border = BorderStroke(1.dp, borderCol),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header: Kind Icon + Summary + Status Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accentColor.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    val icon = when (card.kind) {
                        StewardActionKind.ADD_BILLS -> Icons.Rounded.AddCircleOutline
                        StewardActionKind.UPDATE_BILLS -> Icons.Rounded.Edit
                        StewardActionKind.DELETE_BILLS -> Icons.Rounded.DeleteOutline
                        StewardActionKind.PIN_BILLS -> Icons.Rounded.PushPin
                        StewardActionKind.EXPORT_BILLS -> Icons.Rounded.FileDownload
                    }
                    Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(17.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = card.summary.ifBlank { card.kind.label },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkPrimary,
                    )
                    Text(
                        text = when {
                            isExport -> "${card.exportFormat.label} · ${card.exportedFile?.recordCount ?: 0} 笔"
                            card.kind == StewardActionKind.UPDATE_BILLS -> buildUpdateChangeSummary(card)
                            card.kind == StewardActionKind.DELETE_BILLS -> "将永久删除以下 ${card.targets.size} 笔账单（支持撤销）"
                            card.kind == StewardActionKind.ADD_BILLS -> "将新增以下 ${card.billsToAdd.size} 笔账单"
                            else -> "涉及 ${card.targets.size} 笔账单"
                        },
                        fontSize = 11.sp,
                        color = InkSecondary,
                    )
                }

                val statusLabel = when {
                    isExport -> "已生成"
                    card.status == AssistantActionStatus.PENDING -> "待审核"
                    card.status == AssistantActionStatus.EXECUTED && card.autoExecuted -> "已自动执行"
                    card.status == AssistantActionStatus.EXECUTED -> "已执行"
                    card.status == AssistantActionStatus.REJECTED -> "已取消"
                    else -> "已撤销"
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentColor.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = statusLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            // Target bill previews (for UPDATE / DELETE / PIN)
            if (card.targets.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassCanvasBg)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    visibleTargets.forEachIndexed { idx, t ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = t.merchant,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${t.type.label} · ${t.categoryName} · ${dateFmt.format(Date(t.timestamp))}",
                                    fontSize = 10.sp,
                                    color = InkSecondary
                                )
                            }
                            Text(
                                text = MoneyFormat.centsToDisplay(t.amountCents, t.type),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = when (t.type) {
                                    TransactionType.EXPENSE -> ExpenseRed
                                    TransactionType.INCOME -> IncomeGreen
                                    TransactionType.TRANSFER -> TransferSlate
                                }
                            )
                        }
                        if (idx < visibleTargets.lastIndex) {
                            HorizontalDivider(color = GlassStrokeSoft)
                        }
                    }
                }
            }

            // New bills preview (for ADD_BILLS)
            if (card.billsToAdd.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassCanvasBg)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    visibleAdds.forEach { b ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = b.merchant,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${b.type.label} · ${b.categoryName} · ${b.channel.shortLabel}",
                                    fontSize = 10.sp,
                                    color = InkSecondary
                                )
                            }
                            Text(
                                text = MoneyFormat.centsToDisplay(b.amountCents, b.type),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (b.type == TransactionType.INCOME) IncomeGreen else ExpenseRed
                            )
                        }
                    }
                }
            }
val count = maxOf(card.targets.size, card.billsToAdd.size)
if (count > 5) {
    TextButton(onClick = { expanded.value = !expanded.value }) {
        Text(if (expanded.value) "收起明细" else "展开全部 $count 笔", color = accentColor)
    }
}
            // Export file card details & Save/Share actions
            if (isExport) {
                val ef = card.exportedFile
                if (ef != null) {
                    val kb = ((ef.fileSizeBytes + 1023) / 1024).coerceAtLeast(1)
                    Text(
                        text = "${ef.fileName}（约 ${kb} KB）",
                        fontSize = 11.sp,
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onSaveExport(ef.filePath, ef.fileName, ef.format) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (ef.format == ExportFormat.IMAGE) "存到相册" else "保存文件",
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                        Button(
                            onClick = { onShareExport(ef.filePath, ef.format) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GlassPrimary,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("直接分享", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            } else {
                // Mutation Action Controls
                when (card.status) {
                    AssistantActionStatus.PENDING -> {
                        if (isLargeBatchDelete) {
                            Text(
                                text = "安全提示：批量删除超过 3 笔账单始终需要手动确认",
                                fontSize = 10.sp,
                                color = ExpenseRed
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = onReject,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("拒绝", fontSize = 12.sp, color = InkSecondary)
                            }
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = onApprove,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isDelete) ExpenseRed else GlassPrimary,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text(
                                    text = if (isDelete) "确认删除" else "批准执行",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        if (!isLargeBatchDelete) {
                            OutlinedButton(
                                onClick = onApproveAndAllowAll,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(0.9.dp, GlassPrimary.copy(alpha = 0.35f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = GlassPrimarySoft.copy(alpha = 0.45f),
                                    contentColor = GlassPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                            ) {
                                Text(
                                    text = "批准并「本次对话全部允许」",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    AssistantActionStatus.EXECUTED -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = IncomeGreen,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (card.autoExecuted) "已按本次对话授权自动执行" else "操作已生效",
                                    fontSize = 11.sp,
                                    color = Color(0xFF047857)
                                )
                            }
                            if (card.canUndo) {
                                OutlinedButton(
                                    onClick = onUndo,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("撤销", fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    AssistantActionStatus.REJECTED, AssistantActionStatus.UNDONE -> Unit
                }
            }
        }
    }
}

private fun buildUpdateChangeSummary(card: AssistantActionCard): String {
    val changes = buildList {
        if (card.newCategoryName.isNotBlank()) add("分类→${card.newCategoryName}")
        if (card.newMerchant.isNotBlank()) add("商户→${card.newMerchant}")
        if (card.newType != null) add("类型→${card.newType.label}")
        if (card.newAmountCents != null) add("金额→¥${MoneyFormat.centsToYuanString(card.newAmountCents)}")
        if (card.newNote.isNotBlank()) add("备注→${card.newNote}")
    }
    return if (changes.isEmpty()) "修改以下 ${card.targets.size} 笔账单"
    else "变更内容：${changes.joinToString("，")}"
}
