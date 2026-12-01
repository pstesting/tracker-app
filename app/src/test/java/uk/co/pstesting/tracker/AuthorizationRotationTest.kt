package uk.co.pstesting.tracker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.data.TrackerDatabase
import uk.co.pstesting.tracker.data.WorkoutRepository
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class DelayedAuthorizer : GoogleAuthorizer {
    val successes = mutableListOf<(GoogleAccess) -> Unit>()
    override fun authorize(accountName: String, success: (GoogleAccess) -> Unit, failure: () -> Unit) { successes += success }
}
private class ActivityLauncher : ActivityResultLauncher<IntentSenderRequest>() {
    var destroyed = false
    var launches = 0
    override fun launch(input: IntentSenderRequest, options: ActivityOptionsCompat?) {
        check(!destroyed) { "Attempting to launch an unregistered ActivityResultLauncher" }
        launches++
    }
    override fun unregister() { destroyed = true }
    override val contract: ActivityResultContract<IntentSenderRequest, *> = ActivityResultContracts.StartIntentSenderForResult()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AuthorizationRotationTest {
    private lateinit var database: TrackerDatabase
    private lateinit var model: ConnectionViewModel
    private lateinit var authorizer: DelayedAuthorizer
    private lateinit var consent: PendingIntent
    @Before fun setup() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        context.getSharedPreferences("et0_connection",0).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, TrackerDatabase::class.java).allowMainThreadQueries().build()
        authorizer = DelayedAuthorizer()
        model = ConnectionViewModel(context, SavedStateHandle(), authorizer, WorkoutRepository(database))
        model.updateWorkbook("example_workbook_id")
        model.selectAccount("example@example.com")
        consent = PendingIntent.getActivity(context, 0, Intent("example.CONSENT"), PendingIntent.FLAG_IMMUTABLE)
    }
    @After fun cleanup() { database.close() }

    @Test fun `saving a connection assigns the chosen account and workbook together`() {
        model.chooseForSettings("other@example.com")
        model.saveConnection("https://example.com/spreadsheets/d/invalid_domain")
        assertEquals("example@example.com", model.accountName)
        assertEquals("example_workbook_id", model.workbook)
        model.saveConnection("https://docs.google.com/spreadsheets/d/another_workbook_id/edit#gid=2")
        assertEquals("other@example.com", model.accountName)
        assertEquals("another_workbook_id", model.workbook)
        model.chooseForSettings(null)
        model.saveConnection(model.workbook)
        assertNull(model.accountName)
        assertEquals("another_workbook_id", model.workbook)
        assertTrue(authorizer.successes.isEmpty())
    }

    @Test fun `rotation while authorize is pending delivers consent to the replacement activity`() {
        val original = ActivityLauncher()
        model.request(CheckAction.READ)
        original.unregister() // old Activity destroyed before Google finishes authorize()
        authorizer.successes.single()(GoogleAccess.Consent(consent))
        assertEquals(0, original.launches) // no callback captured the destroyed Activity
        val ticket = assertNotNull(model.pendingResolution.value)
        assertTrue(model.busy)
        val replacement = ActivityLauncher()
        model.launchResolution(ticket.id, replacement)
        assertEquals(1, replacement.launches)
        assertNull(model.pendingResolution.value)
        assertFalse(model.status.contains("failed", ignoreCase = true))
    }

    @Test fun `unregistered launcher cannot consume or fail a retained resolution`() {
        model.request(CheckAction.READ)
        authorizer.successes.single()(GoogleAccess.Consent(consent))
        val ticket = assertNotNull(model.pendingResolution.value)
        model.launchResolution(ticket.id, ActivityLauncher().apply { unregister() })
        assertEquals(ticket, model.pendingResolution.value)
        assertTrue(model.busy)
        val replacement = ActivityLauncher()
        model.launchResolution(ticket.id, replacement)
        assertEquals(1, replacement.launches)
    }

    @Test fun `rotation after launch does not launch the same consent a second time`() {
        model.request(CheckAction.READ)
        authorizer.successes.single()(GoogleAccess.Consent(consent))
        val ticket = assertNotNull(model.pendingResolution.value)
        val first = ActivityLauncher()
        model.launchResolution(ticket.id, first)
        first.unregister()
        val replacement = ActivityLauncher()
        model.launchResolution(ticket.id, replacement)
        assertEquals(1, first.launches)
        assertEquals(0, replacement.launches)
    }

    @Test fun `cancelled flow ignores a delayed result from a previous request`() {
        model.request(CheckAction.READ)
        val oldResult = authorizer.successes.single()
        model.authorisationFailed("Cancelled")
        model.request(CheckAction.READ)
        oldResult(GoogleAccess.Consent(consent))
        assertNull(model.pendingResolution.value)
        authorizer.successes.last()(GoogleAccess.Consent(consent))
        assertNotNull(model.pendingResolution.value)
    }

    @Test fun `sync opt in stays with its workbook when the link changes`() {
        model.request(CheckAction.SYNC)
        assertTrue(authorizer.successes.isEmpty())
        model.enableSync()
        assertTrue(model.syncConfigured)
        assertTrue(model.syncEnabled)
        assertEquals(1,authorizer.successes.size)
        model.authorisationFailed("Cancelled")
        model.updateWorkbook("other_example_workbook")
        assertFalse(model.syncConfigured)
        model.request(CheckAction.SYNC)
        model.resumeSync()
        assertEquals(1,authorizer.successes.size)
        assertFalse(model.syncEnabled)
        model.updateWorkbook("https://docs.google.com/spreadsheets/d/example_workbook_id/edit")
        assertTrue(model.syncConfigured)
    }

    @Test fun `cancelled sync consent pauses retries and keeps queued work`() {
        model.enableSync()
        authorizer.successes.single()(GoogleAccess.Consent(consent))
        assertNotNull(model.pendingResolution.value)
        model.receiveAccess(GoogleAccess.MissingPermission)
        assertTrue(model.syncConfigured)
        assertFalse(model.syncEnabled)
        assertFalse(model.busy)
        assertNull(model.pendingResolution.value)
        model.resumeSync()
        assertTrue(model.syncEnabled)
        assertEquals(2,authorizer.successes.size)
    }
}
