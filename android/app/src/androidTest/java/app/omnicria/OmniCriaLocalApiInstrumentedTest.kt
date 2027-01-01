package app.omnicria

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.omnicria.api.ApiKeyStore
import app.omnicria.api.ApiRequestLogStore
import app.omnicria.api.OmniCriaLocalApiServer
import app.omnicria.core.AgentResult
import app.omnicria.core.ProviderConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class OmniCriaLocalApiInstrumentedTest {
    private var server: OmniCriaLocalApiServer? = null

    @After
    fun tearDown() {
        runCatching { server?.stop() }
        server = null
    }

    @Test
    fun revokingOneTokenKeepsOtherTokensValid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("omnicria_api_keys_v2", Context.MODE_PRIVATE).edit().clear().commit()
        val store = ApiKeyStore(context)

        val (first, firstSecret) = store.create("first")
        val (second, secondSecret) = store.create("second")
        store.revoke(first.id)

        val records = store.list()
        assertEquals(2, records.size)
        assertTrue(records.first { it.id == first.id }.revoked)
        assertTrue(!records.first { it.id == second.id }.revoked)
        assertEquals(null, store.authenticate(firstSecret))
        assertEquals(second.id, store.authenticate(secondSecret)?.id)
    }

    @Test
    fun apiAuthenticatesTokensAndGeneratesWithTheConfiguredAgent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("omnicria_api_keys_v2", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("omnicria_api_logs_v2", Context.MODE_PRIVATE).edit().clear().commit()

        val keyStore = ApiKeyStore(context)
        val logs = ApiRequestLogStore(context)
        val (_, secret) = keyStore.create("instrumented-test")
        val port = ServerSocket(0).use { it.localPort }

        server = OmniCriaLocalApiServer(
            port = port,
            allowLan = false,
            keyStore = keyStore,
            logStore = logs,
            providerConfig = { ProviderConfig(endpoint = "https://example.invalid/v1", model = "test-model") },
            generate = { prompt, _ -> AgentResult(answer = prompt.uppercase()) },
        )
        server!!.start(2_000, false)

        val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        val base = "http://127.0.0.1:$port"

        val health = client.newCall(Request.Builder().url("$base/v1/health").get().build()).execute().use {
            assertEquals(200, it.code)
            JSONObject(it.body!!.string()).getBoolean("ok")
        }
        assertTrue(health)

        val unauthorized = client.newCall(Request.Builder().url("$base/v1/models").get().build()).execute().use {
            it.code
        }
        assertEquals(401, unauthorized)

        val models = client.newCall(
            Request.Builder().url("$base/v1/models").header("Authorization", "Bearer $secret").get().build()
        ).execute().use { response ->
            assertEquals(200, response.code)
            JSONObject(response.body!!.string()).getJSONArray("data").length()
        }
        assertEquals(1, models)

        val body = JSONObject().put("prompt", "hello").toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val generated = client.newCall(
            Request.Builder()
                .url("$base/v1/generate")
                .header("Authorization", "Bearer $secret")
                .post(body)
                .build()
        ).execute().use { response ->
            assertEquals(200, response.code)
            JSONObject(response.body!!.string()).getString("answer")
        }
        assertEquals("HELLO", generated)
        assertEquals(2L, keyStore.list().single().requestCount)
        assertTrue(logs.list().size >= 4)
        assertTrue(logs.list().any { it.status == 401 })
    }
}
