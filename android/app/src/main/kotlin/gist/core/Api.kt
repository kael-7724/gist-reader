package gist.core

import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ApiError(override val message: String, val status: Int = 0) : Exception(message) {
    val isOffline get() = status == 0
    /** The server says the account needs a model or a key before it can translate. */
    val needsAI get() = listOf("API Key", "连接 AI", "余额", "模型").any { it in message }
}

/** Talks to the same endpoints as the website. The session is the site's own year-long cookie. */
class Api(private val prefs: SharedPreferences, var base: String) {
    var onSignedOut: () -> Unit = {}
    val hasSession get() = prefs.getString("session", null) != null
    fun forget() { prefs.edit().remove("session").apply() }

    private val jar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl) = prefs.getString("session", null)?.takeIf { url.toString().startsWith(base) }?.let { listOf(Cookie.Builder().name(NAME).value(it).domain(url.host).build()) } ?: emptyList()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { cookies.firstOrNull { it.name == NAME }?.let { if (it.value.isEmpty() || it.expiresAt < System.currentTimeMillis()) forget() else prefs.edit().putString("session", it.value).apply() } }
    }
    // Sign-in answers with a redirect; the status alone says whether it worked, so it is never followed.
    private val client = OkHttpClient.Builder().cookieJar(jar).followRedirects(false).connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private suspend fun send(request: Request): Pair<String, Int> = suspendCancellableCoroutine { wait ->
        val call = client.newCall(request.newBuilder().header("Accept", "application/json").header("User-Agent", "GistApp/2.0 (Android)").build())
        wait.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (wait.isActive) wait.resumeWithException(ApiError(if (e is InterruptedIOException) "等太久了，稍后再试" else "网络连不上")) }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use { (it.body?.string() ?: "") to it.code } }
                if (wait.isActive) result.fold({ wait.resume(it) }, { wait.resumeWithException(ApiError("网络连不上")) })
            }
        })
    }

    @Serializable private class Failure(val error: String? = null)
    suspend fun request(method: String, path: String, body: String? = null): String {
        val payload = body?.toRequestBody("application/json".toMediaType()) ?: if (method == "GET" || method == "DELETE") null else "".toRequestBody()
        val call = Request.Builder().url(base + path).method(method, payload).build()
        // A dropped connection is common while a device changes networks. Reading again is harmless, so it is tried again quietly.
        var tries = 0; var answer: Pair<String, Int>
        while (true) try { answer = send(call); break } catch (e: ApiError) { if (method != "GET" || ++tries > 2) throw e; delay(tries * 600L) }
        val (text, status) = answer
        if (status == 401) { onSignedOut(); throw ApiError("请重新登录", 401) }
        if (status !in 200..299) throw ApiError(runCatching { json.decodeFromString<Failure>(text).error }.getOrNull() ?: "服务器出错了（$status）", status)
        return text
    }
    inline fun <reified T> read(text: String): T = runCatching { json.decodeFromString<T>(text) }.getOrElse { throw ApiError("服务器返回的内容看不懂", 200) }
    suspend inline fun <reified T> get(path: String): T = read(request("GET", path))
    suspend inline fun <reified B, reified T> send(method: String, path: String, body: B): T = read(request(method, path, json.encodeToString(body)))

    /**
     * Shared accounts are the ones from 手迹: the password goes through 600,000 rounds here and only the result is sent.
     * The plain password follows only when the name is not a shared account: Gist's own older accounts need it.
     */
    suspend fun login(username: String, password: String) {
        val key = withContext(Dispatchers.Default) { derive(username, password) }
        try { login(mapOf("username" to username, "key" to key) + if (username == "admin") mapOf("password" to password) else emptyMap()) }
        catch (e: ApiError) { if (e.status != 401) throw e; login(mapOf("username" to username, "key" to key, "password" to password, "act" to "old")) }
    }
    /** The invite code is all it takes. The new account works on 手迹 as well. */
    suspend fun register(username: String, password: String, code: String) {
        val key = withContext(Dispatchers.Default) { derive(username, password) }
        login(mapOf("act" to "join", "username" to username, "key" to key, "code" to code))
    }
    private suspend fun login(fields: Map<String, String>) {
        val form = FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) }; add("next", "/") }.build()
        val (text, status) = send(Request.Builder().url("$base/login").post(form).build())
        when {
            status == 303 && hasSession -> return
            status == 401 -> throw ApiError("账号或密码不对", 401)
            else -> throw ApiError(runCatching { json.decodeFromString<Failure>(text).error }.getOrNull() ?: if (status == 429) "登录失败次数太多，请 15 分钟后再试" else "登录没有成功，稍后再试", status.coerceAtLeast(1))
        }
    }
    companion object {
        private const val NAME = "gist_session"
        fun derive(name: String, password: String): String {
            fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(plain(password).toCharArray(), "shouji|${plain(name).trim().lowercase()}".toByteArray(), 600_000, 256)).encoded.joinToString("") { "%02x".format(it) }
        }
    }
}
@Serializable class Empty
