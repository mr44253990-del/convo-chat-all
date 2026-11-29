package com.ebchat

import android.content.Context
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.ebchat.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Phase A launch-crash regression tests (§1.6).
 *
 * These run WITHOUT google-services.json (the CI secret is absent), i.e. exactly the
 * configuration that used to crash on launch (F1: FirebaseAuth.getInstance() in
 * ConvoApp.onCreate). If any launch-path guard regresses, MainActivity never reaches
 * RESUMED here and the test fails instead of the user's phone crashing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLaunchTest {

    @Test
    fun `main activity launches to resumed without crashing`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.RESUMED)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun `room cache database opens at version 14`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getDatabase(context)
        assertEquals(14, db.openHelper.readableDatabase.version)
    }

    @Test
    fun `firebase unconfigured does not crash app init`() {
        // ConvoApp.onCreate already ran under Robolectric with no google-services.json in
        // the test resources; reaching this assertion proves the F1 guard held and the
        // app object exists in offline mode.
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.ebchat", context.packageName)
        // Reaching this line at all proves ConvoApp.onCreate survived without Firebase config.
    }

    @Test
    fun `crash guard masks secrets in reports`() {
        val masked = com.ebchat.ui.CrashGuard.maskSecrets(
            "token=abc123XYZ password=hunter2 Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature1234567890 uid=some-user-id"
        )
        assertTrue(!masked.contains("abc123XYZ"))
        assertTrue(!masked.contains("hunter2"))
        assertTrue(!masked.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(!masked.contains("some-user-id"))
        assertTrue(masked.contains("***"))
    }
}
