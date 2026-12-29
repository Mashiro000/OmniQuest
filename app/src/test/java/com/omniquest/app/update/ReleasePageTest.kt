package com.omniquest.app.update

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class ReleasePageTest {
    @Test fun liveGitHubFallback() {
        org.junit.Assume.assumeTrue(System.getenv("OQ_LIVE_UPDATE") == "1")
        val result = fetchLatestPage(OkHttpClient(), "0.0.0") as UpdateResult.Available
        println("Detected ${result.tag} with APK ${result.apk?.name}")
        org.junit.Assert.assertNotNull(result.apk)
    }

    private fun client(tagUrl: String, html: String = "") = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val latest = request.url.encodedPath.endsWith("/latest")
        Response.Builder()
            .request(if (latest) request.newBuilder().url(tagUrl).build() else request)
            .protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(html.toResponseBody()).build()
    }.build()

    @Test fun fallbackChecksVersionAndKeepsBrowserIfAssetsFail() {
        val url = "$GITHUB_REPOSITORY_URL/releases/tag/v1.1.2"
        assertEquals(UpdateResult.UpToDate, fetchLatestPage(client(url), "1.1.2-debug"))
        assertEquals(UpdateResult.Available("v1.1.2", null), fetchLatestPage(client(url), "1.1.1"))
        assertEquals(UpdateResult.Unavailable, fetchLatestPage(client("$url-rc"), "1.1.1"))
        assertEquals(UpdateResult.Unavailable, fetchLatestPage(client("https://example.org/releases/tag/v9.0.0"), "1.1.1"))
    }

    @Test fun onlyUsesAssetsFromTheSelectedRelease() {
        val url = "$GITHUB_REPOSITORY_URL/releases/tag/v1.1.2"
        val html = """
            <a href="/Mashiro000/OmniQuest/releases/download/v1.1.1/OmniQuest.apk">
            <a href="/Mashiro000/OmniQuest/releases/download/v1.1.2/OmniQuest-debug.apk">
            <a href="/Mashiro000/OmniQuest/releases/download/v1.1.2/omniquest1.1.2.apk">
        """
        val result = fetchLatestPage(client(url, html), "1.1.1") as UpdateResult.Available
        assertEquals("$GITHUB_REPOSITORY_URL/releases/download/v1.1.2/omniquest1.1.2.apk", result.apk?.url)
    }
}
