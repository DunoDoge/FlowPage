package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * §13.2 decisive device-side raw WebDAV probe (NOT the app round). Uses the device's own network stack
 * (OkHttp) to run the minimal PROPFIND/MKCOL/PUT against 坚果云 — to distinguish "device network egress"
 * from "app round request logic". Credentials are read from app-private filesDir/jianguoyun_dev.txt
 * (Assume-skip if absent) and used only for a Basic Auth header; NEVER printed. Bodies are truncated to
 * 200 chars (no credentials in WebDAV bodies).
 *
 * Also re-tests with HTTP/1.1-only and a root-level PUT to compare against host `curl` (207/201/201,
 * root PUT 404). Prints `[RC-HTTP]` method + full URL + status + body(≤200).
 */
@RunWith(AndroidJUnit4::class)
class RealHttpProbeDeviceTest {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val clientH1: OkHttpClient by lazy {
        client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
    }

    private fun snip(b: String?): String =
        (b ?: "").replace("\r", " ").replace("\n", " ").let { if (it.length <= 200) it else it.substring(0, 200) }

    private fun exec(c: OkHttpClient, method: String, url: String, auth: String, body: RequestBody?, depth: Boolean): Pair<Int, String> {
        val b = Request.Builder().url(url).header("Authorization", auth)
        if (depth) b.header("Depth", "0")
        val req = b.method(method, body ?: ByteArray(0).toRequestBody(null)).build()
        c.newCall(req).execute().use { r -> return r.code to snip(r.body?.string()) }
    }

    @Test
    fun rawWebDavProbe() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val f = File(ctx.filesDir, "jianguoyun_dev.txt")
        Assume.assumeTrue("credential file not pushed; skipping", f.exists())
        val lines = f.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        Assume.assumeTrue("need account + app-password", lines.size >= 2)
        val auth = Credentials.basic(lines[0], lines[1])

        val ts = System.currentTimeMillis()
        val base = "https://dav.jianguoyun.com/dav/"
        val selftest = "${base}flowpage-selftest/"
        val probeH2 = "${base}flowpage-probe-$ts/"
        val probeH1 = "${base}flowpage-probe-h1-$ts/"
        val propfind = ("<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>")
            .toRequestBody("application/xml".toMediaTypeOrNull())
        val json = "{\"t\":1}".toRequestBody("application/json".toMediaTypeOrNull())

        val (pf, pb) = exec(client, "PROPFIND", selftest, auth, propfind, depth = true)
        println("[RC-HTTP] PROPFIND $selftest -> status=$pf body=$pb")

        val (m2, mb2) = exec(client, "MKCOL", probeH2, auth, null, depth = false)
        println("[RC-HTTP] MKCOL $probeH2 -> status=$m2 body=$mb2")
        val (p2, pb2) = exec(client, "PUT", "${probeH2}t.json", auth, json, depth = false)
        println("[RC-HTTP] PUT ${probeH2}t.json -> status=$p2 body=$pb2")

        val (m1, mb1) = exec(clientH1, "MKCOL", probeH1, auth, null, depth = false)
        println("[RC-HTTP][h1] MKCOL $probeH1 -> status=$m1 body=$mb1")
        val (p1, pb1) = exec(clientH1, "PUT", "${probeH1}t.json", auth, json, depth = false)
        println("[RC-HTTP][h1] PUT ${probeH1}t.json -> status=$p1 body=$pb1")

        val (pr, prb) = exec(client, "PUT", "${base}flowpage-rootprobe-$ts.json", auth, json, depth = false)
        println("[RC-HTTP] PUT(root) ${base}flowpage-rootprobe-$ts.json -> status=$pr body=$prb")
    }
}