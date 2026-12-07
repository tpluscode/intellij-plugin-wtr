package com.github.tpluscode.wtr

import com.intellij.notification.NotificationAction
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class WtrRerunScopeNotificationTest : BasePlatformTestCase() {
    fun testNotificationExplainsWholeFileAndSnapshotScope() {
        val notification = WtrRerunScopeNotification.createNotification(myFixture.project, 2, true)

        assertTrue(notification?.content.orEmpty().contains("all tests in 2 file(s)"))
        assertTrue(notification?.content.orEmpty().contains("may affect passing tests"))
        assertFalse(WtrRerunScopeNotification.isSuppressed(myFixture.project))
    }

    fun testGutterRunNotificationExplainsWholeFileAndSnapshotScope() {
        val notification = WtrRerunScopeNotification.createFileRunNotification(myFixture.project, true)

        assertEquals("Web Test Runner runs whole files", notification?.title)
        assertTrue(notification?.content.orEmpty().contains("this run will run all tests in 1 file(s)"))
        assertTrue(notification?.content.orEmpty().contains("may affect passing tests"))
    }

    fun testDontShowAgainActionSuppressesFutureNotifications() {
        val notification = WtrRerunScopeNotification.createNotification(myFixture.project, 1, false)
            ?: error("Expected a notification before suppression")
        val action = notification.actions.single() as NotificationAction
        val event = AnActionEvent.createEvent(
            DataContext { null },
            Presentation(),
            "",
            ActionUiKind.NONE,
            null,
        )

        action.actionPerformed(event, notification)

        assertTrue(WtrRerunScopeNotification.isSuppressed(myFixture.project))
        assertNull(WtrRerunScopeNotification.createNotification(myFixture.project, 1, false))
        assertNull(WtrRerunScopeNotification.createFileRunNotification(myFixture.project, false))
    }
}