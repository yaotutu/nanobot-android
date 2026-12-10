package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.model.newTopicWorkspaceScope
import com.nanobot.android.feature.chat.model.usesExpandedWorkspacePicker
import com.nanobot.android.core.model.DefaultAccessMode
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.WorkspaceControls
import com.nanobot.android.core.model.WorkspaceSandboxStatus
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.feature.chat.ui.workspaceRestrictionLabel
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceSelectionTest {
    private val defaultScope = WorkspaceScope("/srv/default", "Default", WorkspaceAccessMode.FULL)
    private val catalog = WorkspacesPayload(1, DefaultAccessMode.DEFAULT, defaultScope, WorkspaceControls(true, false))

    @Test
    fun restrictionLabelRequiresGatewayEvidenceForSystemIsolation() {
        val reported = WorkspaceSandboxStatus(
            restrictToWorkspace = true,
            workspaceRoot = "/srv/default",
            level = "system",
            enforced = true,
            provider = "test",
            providerLabel = "Test",
            summary = "",
        )
        val restricted = defaultScope.copy(accessMode = WorkspaceAccessMode.RESTRICTED)
        // 只有显式启用且声明为 system 才能显示系统隔离；旧协议缺字段保持未知。
        assertEquals(R.string.workspace_restriction_system, workspaceRestrictionLabel(restricted.copy(sandboxStatus = reported)))
        assertEquals(R.string.workspace_restriction_application, workspaceRestrictionLabel(
            restricted.copy(sandboxStatus = reported.copy(level = "application", enforced = false)),
        ))
        assertEquals(R.string.workspace_restriction_unknown, workspaceRestrictionLabel(restricted))
        assertEquals(R.string.workspace_restriction_unknown, workspaceRestrictionLabel(
            restricted.copy(sandboxStatus = reported.copy(enforced = false)),
        ))
        assertEquals(R.string.workspace_restriction_off, workspaceRestrictionLabel(defaultScope))
    }

    @Test
    fun expandedPickerRequiresRoomForBothPanes() {
        // 600dp 竖屏平板也能使用双栏，宽但低的窗口仍保留手机布局。
        assertEquals(false, usesExpandedWorkspacePicker(599, 800))
        assertEquals(false, usesExpandedWorkspacePicker(850, 479))
        assertEquals(true, usesExpandedWorkspacePicker(600, 480))
    }

    @Test
    fun currentGatewayCatalogDoesNotRequireLegacyFullAccessFlag() {
        // 当前 Gateway 省略旧字段，由 can_change_project 授权；收藏、最近和浏览能力仍应保留。
        val decoded = Json.decodeFromString<WorkspacesPayload>(
            """
            {
              "schema_version": 1, "default_access_mode": "default",
              "default_scope": {"project_path": "/srv/default", "access_mode": "restricted"},
              "controls": {"can_change_project": true, "can_browse_directories": true, "can_resolve_project": true},
              "favorite_projects": [{"path": "/srv/favorite", "name": "Favorite"}],
              "recent_projects": [{"path": "/srv/recent", "name": "Recent"}]
            }
            """.trimIndent(),
        )
        assertEquals(true, decoded.controls.canUseFullAccess)
        assertEquals(false, WorkspaceControls(canChangeProject = false).canUseFullAccess)
        assertEquals(false, WorkspaceControls(true, false).canUseFullAccess)
        assertEquals(true, decoded.controls.canBrowseDirectories)
        assertEquals(true, decoded.controls.canResolveProject)
        assertEquals("/srv/favorite", decoded.favoriteProjects.single().path)
        assertEquals("/srv/recent", decoded.recentProjects.single().path)
    }

    @Test
    fun relativePathsAndUnavailableCapabilityAreRejected() {
        // 目录没有来自客户端历史的兜底；只有 Gateway 允许时，才接受新输入的路径。
        assertNull(newTopicWorkspaceScope("relative/path", defaultScope, catalog))
        assertNull(newTopicWorkspaceScope("/srv/new", defaultScope, catalog.copy(controls = WorkspaceControls(false, false))))
    }

    @Test
    fun customDirectoryUsesGatewayAccessCapability() {
        // 从完全访问工作区改选目录时，不能把权限提升到 Gateway 未授权的范围。
        val restricted = newTopicWorkspaceScope(" /srv/new project ", defaultScope, catalog)
        assertEquals("/srv/new project", restricted?.projectPath)
        assertEquals("new project", restricted?.projectName)
        assertEquals(WorkspaceAccessMode.RESTRICTED, restricted?.accessMode)
        assertEquals(true, restricted?.restrictToWorkspace)
        assertNull(restricted?.sandboxStatus)
        val allowed = catalog.copy(controls = WorkspaceControls(true, true))
        assertEquals(WorkspaceAccessMode.FULL, newTopicWorkspaceScope("/srv/new", defaultScope, allowed)?.accessMode)
    }

    @Test
    fun enteringTheDefaultPathUsesTheServerScope() {
        // 恢复默认目录直接使用 Gateway 确认的元数据与权限，不从当前草稿反推。
        assertEquals(defaultScope, newTopicWorkspaceScope("/srv/default/", defaultScope, catalog))
    }
}
