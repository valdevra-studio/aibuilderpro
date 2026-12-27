package com.example.feature.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.database.GitCommitEntity
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bottom sheet listing durable project restore points (backed by Room + workspace snapshots).
 * Users can create a manual restore point or safely roll back with an automatic safety backup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestorePointsSheet(
    projectName: String,
    restorePoints: List<GitCommitEntity>,
    isBuilding: Boolean,
    onCreateRestorePoint: (String) -> Unit,
    onRollback: (GitCommitEntity) -> Unit,
    onDismiss: () -> Unit
) {
    var pendingRollback by remember { mutableStateOf<GitCommitEntity?>(null) }
    var labelInput by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .testTag("restore_points_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.History,
                    contentDescription = null,
                    tint = ElectricCyan,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Restore Points & Rollback", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "$projectName · ${restorePoints.size} saved snapshot(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Save manual restore point bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    placeholder = { Text("Checkpoint label (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("restore_point_label_input")
                )
                FilledTonalButton(
                    onClick = {
                        onCreateRestorePoint(labelInput.trim().ifBlank { "Manual restore point" })
                        labelInput = ""
                    },
                    enabled = !isBuilding,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = EmeraldSuccess.copy(alpha = 0.16f),
                        contentColor = EmeraldSuccess
                    ),
                    modifier = Modifier.testTag("save_restore_point_button")
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save")
                }
            }

            if (isBuilding) {
                Text(
                    text = "A build is currently running — rollback is enabled once it finishes or stops.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AmberWarning
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (restorePoints.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("No restore points yet", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Restore points are created automatically before every AI improvement and after generation. Tap Save above to create one now.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(restorePoints, key = { it.id }) { commit ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_point_item_${commit.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = ElectricCyan.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = "#${commit.id.take(6)}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = ElectricCyan,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = fmt.format(Date(commit.createdAt)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = commit.message,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${commit.branch} · ${commit.filesChangedCount} change(s)" +
                                            if (commit.diffSummary.isNotBlank()) " · ${commit.diffSummary}" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { pendingRollback = commit },
                                    enabled = !isBuilding,
                                    modifier = Modifier.testTag("rollback_btn_${commit.id}")
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Rollback")
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    pendingRollback?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRollback = null },
            title = { Text("Rollback to #${target.id.take(6)}?") },
            text = {
                Text(
                    "Your workspace will be restored to \"${target.message}\".\n\nA safety backup snapshot of your current files will be saved automatically first so you can undo this rollback.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRollback = null
                        onDismiss()
                        onRollback(target)
                    },
                    modifier = Modifier.testTag("confirm_rollback_button")
                ) {
                    Text("Rollback Now", color = AmberWarning)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRollback = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
