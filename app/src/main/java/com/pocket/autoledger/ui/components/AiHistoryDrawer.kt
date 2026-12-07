package com.pocket.autoledger.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocket.autoledger.data.db.AiAssistantMode
import com.pocket.autoledger.data.db.AiChatSessionEntity
import com.pocket.autoledger.ui.theme.ExpenseRed
import com.pocket.autoledger.ui.theme.GlassCardBorder
import com.pocket.autoledger.ui.theme.GlassCardSolid
import com.pocket.autoledger.ui.theme.GlassPrimary
import com.pocket.autoledger.ui.theme.GlassPrimarySoft
import com.pocket.autoledger.ui.theme.IncomeGreen
import com.pocket.autoledger.ui.theme.InkPrimary
import com.pocket.autoledger.ui.theme.InkSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AiHistoryPanel(
    sessions: List<AiChatSessionEntity>,
    activeSessionId: String?,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onClearAll: () -> Unit,
    onNewChat: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    var confirmClearAll by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.History, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(19.dp))
                Text(
                    text = "历史对话（${sessions.size}）",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkPrimary
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (sessions.isNotEmpty()) {
                    TextButton(
                        onClick = { confirmClearAll = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = ExpenseRed, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("清空", fontSize = 12.sp, color = ExpenseRed)
                    }
                }
                TextButton(
                    onClick = onNewChat,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = GlassPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("新对话", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = GlassPrimary)
                }
                TextButton(
                    onClick = onBack,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("返回", fontSize = 12.sp, color = InkSecondary)
                }
            }
        }

        if (sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("暂无历史对话记录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = InkPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text("在记账助手或账单小管家发送消息后会自动本地保存，可随时查看或删除", fontSize = 12.sp, color = InkSecondary)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(sessions, key = { it.id }) { session ->
                    val isCurrent = session.id == activeSessionId
                    val mode = AiAssistantMode.fromName(session.mode)
                    val badgeColor = if (mode == AiAssistantMode.STEWARD) IncomeGreen else GlassPrimary

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isCurrent) GlassPrimarySoft.copy(alpha = 0.72f) else GlassCardSolid,
                        border = BorderStroke(
                            width = if (isCurrent) 1.2.dp else 1.dp,
                            color = if (isCurrent) GlassPrimary.copy(alpha = 0.45f) else GlassCardBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectSession(session.id) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = mode.shortLabel,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeColor
                                        )
                                    }
                                    Text(
                                        text = session.title.ifBlank { mode.label },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Text(
                                    text = "${session.messageCount} 条消息 · ${fmt.format(Date(session.updatedAt))}",
                                    fontSize = 11.sp,
                                    color = InkSecondary
                                )
                            }
                            IconButton(
                                onClick = { onDeleteSession(session.id) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除对话",
                                    tint = ExpenseRed.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("清空全部 AI 历史对话？", fontWeight = FontWeight.Bold) },
            text = { Text("将删除所有本地保存的对话记录（不影响你已入账的账单数据）。") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearAll = false
                        onClearAll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ExpenseRed, contentColor = Color.White)
                ) { Text("确认清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("取消") }
            }
        )
    }
}
