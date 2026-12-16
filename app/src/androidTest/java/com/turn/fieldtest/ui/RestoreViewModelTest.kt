package com.turn.fieldtest.ui

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.turn.fieldtest.TurnApplication
import com.turn.fieldtest.data.export.PendingRestore
import com.turn.fieldtest.data.export.RestoreSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestoreViewModelTest {
    private val zero = RestoreSummary.Counts(0, 0)
    private val pending = PendingRestore("b.json", RestoreSummary(zero, RestoreSummary.Counts(1, 0), zero, zero, zero, zero))

    @Test fun cancelIsIgnoredWhileRestoringAndWorksOtherwise() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as TurnApplication
        val store = ViewModelStore()
        val vm = withContext(Dispatchers.Main) {
            TurnRuntimeViewModel(app).also { store.put("restore", it); withTimeout(20_000) { while (it.appState.startupLoading) delay(50) } }
        }
        withContext(Dispatchers.Main) {
            vm.appState.pendingRestore = pending; vm.appState.restoreBusy = true
            vm.cancelRestore()
            assertNotNull("cancel must be ignored mid-restore", vm.appState.pendingRestore)
            vm.appState.restoreBusy = false
            vm.cancelRestore()
            assertNull(vm.appState.pendingRestore)
            assertTrue(vm.appState.lastDataAction.endsWith("Nothing was changed."))
            // And restoring is refused during an export.
            vm.appState.realExportBusy = true
            assertEquals("Wait for the export to finish before restoring.", vm.appState.restoreBlockedReason)
        }
        withContext(Dispatchers.Main) { store.clear() }
    }
}
