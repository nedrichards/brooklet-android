package com.nedrichards.brooklet.wearprofile

import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TARGET = "com.nedrichards.brooklet.profile"
private const val TIMEOUT = 15_000L

@RunWith(AndroidJUnit4::class)
class WearProfileGenerator {
    @get:Rule val profile = BaselineProfileRule()

    @Test fun startup() = profile.collect(
        maxIterations = 4,
        stableIterations = 2,
        packageName = TARGET,
        includeInStartupProfile = true,
        filterPredicate = { "Lcom/nedrichards/brooklet/" in it },
    ) {
        pressHome()
        startActivityAndWait()
    }

    @Test fun readAndRefresh() = profile.collect(
        maxIterations = 4,
        stableIterations = 2,
        packageName = TARGET,
        filterPredicate = {
            ("Lcom/nedrichards/brooklet/" in it || "Landroidx/wear/compose/" in it) &&
                "ProfileInboxActivity" !in it
        },
    ) {
        fun find(label: String) = checkNotNull(device.wait(Until.findObject(By.text(label)), TIMEOUT)) {
            "Missing $label"
        }
        val w = device.displayWidth
        val h = device.displayHeight
        startActivityAndWait(Intent().setClassName(TARGET, "com.nedrichards.brooklet.wear.ProfileInboxActivity"))
        find("Story 1")
        device.waitForIdle()
        val y = find("Story 1").visibleCenter.y
        device.swipe(w * 86 / 100, y, w / 3, y, 34)
        device.waitForIdle()
        if (!device.hasObject(By.text("Undo mark read"))) device.click(w * 4 / 5, y)
        find("Undo mark read").click()
        check(device.wait(Until.gone(By.text("Undo mark read")), TIMEOUT))
        find("Journal")
        device.waitForIdle()
        find("Story 1").click()
        find("Field notes")
        device.swipe(w / 2, 3 * h / 4, w / 2, h / 4, 24)
        device.waitForIdle()
        device.pressBack()
        find("Story 2")
        device.waitForIdle()
        find("Brooklet").click()
        find("Recently read")
        device.waitForIdle()
        device.swipe(w / 2, 3 * h / 4, w / 2, h / 3, 25)
        device.waitForIdle()
        find("Sync now").click()
        device.pressBack()
        find("Story 2")
        device.waitForIdle()
        device.swipe(w / 2, 3 * h / 4, w / 2, h / 4, 24)
        device.waitForIdle()
    }
}
