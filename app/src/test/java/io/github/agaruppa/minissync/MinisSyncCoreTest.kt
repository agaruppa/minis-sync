package io.github.agaruppa.minissync

import androidx.test.core.app.ApplicationProvider
import io.github.agaruppa.minissync.data.SyncSettingsStore
import io.github.agaruppa.minissync.data.SyncTaskStore
import io.github.agaruppa.minissync.mcp.SyncMcpHandler
import io.github.agaruppa.minissync.rclone.RcloneConfigManager
import io.github.agaruppa.minissync.rclone.RcloneEngine
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MinisSyncCoreTest {

    @Test
    fun extractDriveFolderIdAndConfigRoundTrip() = runTest {
        assertEquals(
            "1AbCdEfGhIjKlMnOpQrStUv",
            RcloneConfigManager.extractDriveFolderId("https://drive.google.com/drive/u/0/folders/1AbCdEfGhIjKlMnOpQrStUv?usp=sharing"),
        )
        assertEquals(
            "1AbCdEfGhIjKlMnOpQrStUv",
            RcloneConfigManager.extractDriveFolderId("1AbCdEfGhIjKlMnOpQrStUv"),
        )

        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val cfgMgr = RcloneConfigManager(ctx)
        val entry = cfgMgr.upsertGoogleDriveRemote(
            name = "gdrive-crm",
            tokenJson = """{"access_token":"ya29.test","token_type":"Bearer"}""",
            folderUrlOrId = "https://drive.google.com/drive/folders/1AbCdEfGhIjKlMnOpQrStUv",
        )
        assertEquals("gdrive-crm", entry.name)
        assertEquals("drive", entry.type)
        assertEquals("1AbCdEfGhIjKlMnOpQrStUv", entry.rootFolderId)
        assertTrue(cfgMgr.listRemotes().any { it.name == "gdrive-crm" })
    }

    @Test
    fun extractAuthorizeTokenWorks() {
        val sample = """
            Paste the following into your remote machine --->
            {"access_token":"ya29.abc","token_type":"Bearer","refresh_token":"1//xyz"}
            <---End paste
        """.trimIndent()
        val tok = RcloneEngine.extractAuthorizeToken(sample)
        assertEquals("""{"access_token":"ya29.abc","token_type":"Bearer","refresh_token":"1//xyz"}""", tok)
    }

    @Test
    fun mcpHandlerToolsListAndTaskCrudWork() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = SyncSettingsStore(ctx)
        val cfgMgr = RcloneConfigManager(ctx)
        val taskStore = SyncTaskStore(ctx)
        val engine = RcloneEngine(ctx, cfgMgr, taskStore)
        val handler = SyncMcpHandler(settings, cfgMgr, taskStore, engine)

        val listResp = JSONObject(handler.handleJsonRpc("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""))
        val tools = listResp.getJSONObject("result").getJSONArray("tools")
        assertTrue(tools.length() >= 10)

        val upsertResp = JSONObject(
            handler.handleJsonRpc(
                """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"sync_upsert_task","arguments":{"name":"CRM Sync","local_path":"/storage/emulated/0/Minis/crm-sync","remote_name":"gdrive-crm","mode":"bisync"}}}""",
            ),
        )
        val result = upsertResp.getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        val payload = JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text"))
        assertTrue(payload.getBoolean("saved"))
        assertEquals("CRM Sync", payload.getJSONObject("task").getString("name"))
    }
}
