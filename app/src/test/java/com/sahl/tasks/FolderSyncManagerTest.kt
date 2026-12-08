package com.sahl.tasks

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class FolderSyncManagerTest {
    @Test fun sendsExplicitFolderChangedBroadcastWithTreeUri() {
        val app = RuntimeEnvironment.getApplication()
        val treeUri = "content://com.android.externalstorage.documents/tree/primary%3ASahl%20Tasks"

        FolderSyncManager.get(app).broadcastChanged(Uri.parse(treeUri))

        val intent = shadowOf(app).broadcastIntents.single {
            it.action == "com.sahl.sync.ACTION_FOLDER_CHANGED"
        }
        assertEquals("com.aly.sahlsync", intent.component?.packageName)
        assertEquals("com.aly.sahlsync.FolderChangedReceiver", intent.component?.className)
        assertEquals(treeUri, intent.getStringExtra("folder_uri"))
    }
}
