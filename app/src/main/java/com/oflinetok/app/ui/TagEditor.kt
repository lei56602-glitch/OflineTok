package com.oflinetok.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.oflinetok.app.data.VideoMeta
import com.oflinetok.app.data.normalizeTag

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagEditorDialog(
    meta: VideoMeta,
    allTags: List<TagCount>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
    aiTags: List<String> = emptyList(),
    onConfirmAi: (String) -> Unit = {},
    onRejectAi: (String) -> Unit = {},
) {
    var input by remember { mutableStateOf("") }
    val typed = normalizeTag(input)

    fun submit() {
        // Commas let the user add several tags at once: "cat, funny, 2024".
        input.split(',').forEach { onAdd(it) }
        input = ""
    }

    val suggestions = allTags
        .map { it.tag }
        .filter { it !in meta.tags && (typed == null || it.contains(typed)) }
        .take(30)

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        title = { Text("标签") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("添加标签，例如 猫") },
                    prefix = { Text("#") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = ::submit, enabled = typed != null) {
                            Icon(Icons.Filled.Add, "添加标签")
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(16.dp))
                if (meta.tags.isEmpty()) {
                    Text(
                        "此视频暂无标签。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text("当前视频标签", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        meta.tags.sorted().forEach { tag ->
                            InputChip(
                                selected = true,
                                onClick = { onRemove(tag) },
                                label = { Text("#$tag") },
                                trailingIcon = {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = "移除 $tag",
                                        modifier = Modifier.height(InputChipDefaults.IconSize),
                                    )
                                },
                            )
                        }
                    }
                }

                if (aiTags.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text("\u2728 当前视频的 AI 标签", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "由 AI 添加，与手动标签分开。正确可转为手动标签，错误会移除并反馈。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    aiTags.forEach { tag ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("\u2728 #$tag", color = TokCyan, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onConfirmAi(tag) }) { Text("正确") }
                            TextButton(onClick = { onRejectAi(tag) }) { Text("错误") }
                        }
                    }
                }

                if (suggestions.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text("我的标签", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.forEach { tag ->
                            SuggestionChip(
                                onClick = {
                                    onAdd(tag)
                                    input = ""
                                },
                                label = { Text("#$tag") },
                            )
                        }
                    }
                }
            }
        },
    )
}
