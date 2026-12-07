package ai.onecore.core.vault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

sealed interface GitHubAuthResult {
    data class Success(val token: String, val username: String) : GitHubAuthResult
    data class Error(val message: String) : GitHubAuthResult
}

object GitHubDeviceAuth {
    // Public OAuth App Client ID for GitHub Device Flow (can be overridden by user if needed)
    const val DEFAULT_CLIENT_ID = "178c6fc778ccc68e1d6a"

    suspend fun requestDeviceCode(
        clientId: String = DEFAULT_CLIENT_ID,
        scope: String = "repo workflow read:user",
    ): Result<GitHubDeviceCode> = withContext(Dispatchers.IO) {
        runCatching {
            val form = "client_id=${enc(clientId)}&scope=${enc(scope)}"
            val json = postForm("https://github.com/login/device/code", form)
            if (json.has("error")) {
                error(json.optString("error_description", json.optString("error")))
            }
            GitHubDeviceCode(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUri = json.optString("verification_uri", "https://github.com/login/device"),
                expiresInSec = json.optInt("expires_in", 900),
                intervalSec = json.optInt("interval", 5).coerceAtLeast(5),
            )
        }
    }

    suspend fun pollForToken(
        device: GitHubDeviceCode,
        clientId: String = DEFAULT_CLIENT_ID,
    ): GitHubAuthResult = withContext(Dispatchers.IO) {
        var waitMs = device.intervalSec * 1000L
        val deadline = System.currentTimeMillis() + device.expiresInSec * 1000L

        while (System.currentTimeMillis() < deadline) {
            delay(waitMs)
            val form = "client_id=${enc(clientId)}&device_code=${enc(device.deviceCode)}&grant_type=${enc("urn:ietf:params:oauth:grant-type:device_code")}"
            val res = runCatching { postForm("https://github.com/login/oauth/access_token", form) }
                .getOrElse { return@withContext GitHubAuthResult.Error(it.message ?: "Network error") }

            val accessToken = res.optString("access_token")
            if (accessToken.isNotBlank()) {
                val username = fetchUsername(accessToken)
                return@withContext GitHubAuthResult.Success(accessToken, username)
            }

            when (res.optString("error")) {
                "authorization_pending" -> continue
                "slow_down" -> waitMs += 5000L
                "expired_token" -> return@withContext GitHubAuthResult.Error("Code expired. Please try again.")
                "access_denied" -> return@withContext GitHubAuthResult.Error("Authorization was cancelled.")
                else -> {
                    val desc = res.optString("error_description", res.optString("error", "Unknown error"))
                    return@withContext GitHubAuthResult.Error(desc)
                }
            }
        }
        GitHubAuthResult.Error("Timed out waiting for GitHub authorization.")
    }

    private fun fetchUsername(token: String): String = runCatching {
        val conn = (URL("https://api.github.com/user").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "OneCore-Android")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        JSONObject(body).optString("login", "github-user")
    }.getOrDefault("github-user")

    private fun postForm(url: String, formBody: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        return JSONObject(text)
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
