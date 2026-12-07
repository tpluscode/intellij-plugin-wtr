package com.github.tpluscode.wtr

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project

internal object WtrRerunScopeNotification {
    private const val GROUP_ID = "Web Test Runner File Scope"
    private const val SUPPRESSION_KEY = "com.github.tpluscode.wtr.rerunScopeNotificationSuppressed"

    fun show(project: Project, fileCount: Int, updateSnapshots: Boolean) {
        createNotification(project, fileCount, updateSnapshots)?.notify(project)
    }

    fun showFileRun(project: Project, updateSnapshots: Boolean) {
        createFileRunNotification(project, updateSnapshots)?.notify(project)
    }

    fun createNotification(project: Project, fileCount: Int, updateSnapshots: Boolean): Notification? =
        createNotification(project, fileCount, updateSnapshots, isRerun = true)

    fun createFileRunNotification(project: Project, updateSnapshots: Boolean): Notification? =
        createNotification(project, 1, updateSnapshots, isRerun = false)

    private fun createNotification(
        project: Project,
        fileCount: Int,
        updateSnapshots: Boolean,
        isRerun: Boolean,
    ): Notification? {
        val properties = PropertiesComponent.getInstance(project)
        if (properties.getBoolean(SUPPRESSION_KEY)) return null

        val runLabel = if (isRerun) "rerun" else "run"
        val title = if (isRerun) "Web Test Runner reruns whole files" else "Web Test Runner runs whole files"
        val snapshotNotice = if (updateSnapshots) {
            " Snapshot updates are enabled and may affect passing tests in those files."
        } else {
            ""
        }
        return NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(
                title,
                "WTR cannot filter individual tests; this $runLabel will run all tests in $fileCount file(s).$snapshotNotice",
                NotificationType.INFORMATION,
            )
            .addAction(
                NotificationAction.createSimpleExpiring("Don't show again", "wtr.rerunScope.dontShowAgain") {
                    properties.setValue(SUPPRESSION_KEY, true)
                },
            )
    }

    fun isSuppressed(project: Project): Boolean =
        PropertiesComponent.getInstance(project).getBoolean(SUPPRESSION_KEY)
}