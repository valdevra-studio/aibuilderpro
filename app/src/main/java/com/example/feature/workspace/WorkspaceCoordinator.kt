package com.example.feature.workspace

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.core.database.ApiEndpointEntity
import com.example.feature.codeeditor.EditorTabState
import com.example.feature.terminal.TerminalSession
import kotlinx.serialization.Serializable

@Serializable
enum class WorkspaceToolTab(val label: String, val iconName: String) {
    EDITOR("Editor", "code"),
    FILES("Files", "folder"),
    PREVIEW("Preview", "preview"),
    TERMINAL("Terminal", "terminal"),
    API("API", "api"),
    GIT("Git", "git");

    val icon: ImageVector
        get() = when (this) {
            EDITOR -> Icons.Rounded.Code
            FILES -> Icons.Rounded.Folder
            PREVIEW -> Icons.Rounded.PlayCircle
            TERMINAL -> Icons.Rounded.Terminal
            API -> Icons.Rounded.Api
            GIT -> Icons.Rounded.AccountTree
        }
}

@Stable
class WorkspaceCoordinator(
    initialTab: WorkspaceToolTab,
    initialFilePath: String?,
    initialLine: Int? = null
) {
    var activeTab by mutableStateOf(initialTab)
    var pendingFilePath by mutableStateOf(initialFilePath)
    var pendingFileLine by mutableStateOf<Int?>(initialLine)
    var fileOpenNonce by mutableIntStateOf(if (initialFilePath != null) 1 else 0)
    var pendingEndpointDraft by mutableStateOf<ApiEndpointEntity?>(null)
    var unsavedTabsCount by mutableIntStateOf(0)
    var diagnosticCount by mutableIntStateOf(0)

    // Preserved Code Editor state across workspace tab switches
    val editorTabs = mutableStateListOf<EditorTabState>()
    var activeEditorTabIndex by mutableIntStateOf(0)
    var editorDarkMode by mutableStateOf(true)
    var editorFontSizeSp by mutableIntStateOf(13)
    var editorWordWrap by mutableStateOf(false)

    // Preserved Terminal state across workspace tab switches
    val terminalSessions = mutableStateListOf(TerminalSession(1, "Session 1"))
    var activeTerminalSessionIndex by mutableIntStateOf(0)

    fun openFileInEditor(path: String, line: Int? = null) {
        pendingFilePath = path
        pendingFileLine = line
        fileOpenNonce++
        activeTab = WorkspaceToolTab.EDITOR
    }

    fun clearTabDirtyForPath(path: String) {
        for (i in editorTabs.indices) {
            if (editorTabs[i].path == path && editorTabs[i].isDirty) {
                editorTabs[i] = editorTabs[i].copy(isDirty = false)
            }
        }
        unsavedTabsCount = editorTabs.count { it.isDirty }
    }

    fun clearAllTabsDirty() {
        for (i in editorTabs.indices) {
            if (editorTabs[i].isDirty) {
                editorTabs[i] = editorTabs[i].copy(isDirty = false)
            }
        }
        unsavedTabsCount = 0
    }

    fun openEndpointInApiManager(endpoint: ApiEndpointEntity) {
        pendingEndpointDraft = endpoint
        activeTab = WorkspaceToolTab.API
    }

    fun consumePendingEndpoint(): ApiEndpointEntity? {
        val ep = pendingEndpointDraft
        pendingEndpointDraft = null
        return ep
    }
}
