package com.github.tpluscode.wtr

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project

internal object WtrRerunScopeNotification {
    private const val GROUP_ID = "Web Test Runner Rerun"
    private const val SUPPRESSION_KEY = "com.github.tpluscode.wtr.rerunScopeNotificationSuppressed"

    fun show(project: Project, fileCount: Int, updateSnapshots: Boolean) {
        createNotification(project, fileCount, updateSnapshots)?.notify(project)
    }

    fun createNotification(project: Project, fileCount: Int, updateSnapshots: Boolean): Notification? {
        val properties = PropertiesComponent.getInstance(project)
        if (properties.getBoolean(SUPPRESSION_KEY)) return null

        val snapshotNotice = if (updateSnapshots) {
            " Snapshot updates are enabled and may affect passing tests in those files."
        } else {
            ""
        }
        return NotificationGroupManager.getInstance()
            .getNotificationGroup(GROUP_ID)
            .createNotification(
                "Web Test Runner reruns whole files",
                "WTR cannot filter individual tests; this rerun will run all tests in $fileCount file(s).$snapshotNotice",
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