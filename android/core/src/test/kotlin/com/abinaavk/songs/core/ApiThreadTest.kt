package com.abinaavk.songs.core

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.Executors

/** Android stops an app that reads from the network on its main thread, so the API must never read on the caller's thread. */
class ApiThreadTest {
    @Test
    fun readsResponsesOffTheCallersThread() = runBlocking<Unit> {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"google":false,"registration":"open"}"""))
        server.enqueue(MockResponse().setBody("""{"user":{"id":1,"email":"a@b.c"}}"""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"auth","message":"Sign in required."}"""))
        server.start()
        val readers = Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder().addNetworkInterceptor { chain ->
            val res = chain.proceed(chain.request())
            val body = res.body ?: return@addNetworkInterceptor res
            val source = object : ForwardingSource(body.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    readers += Thread.currentThread().name
                    return super.read(sink, byteCount)
                }
            }.buffer()
            res.newBuilder().body(source.asResponseBody(body.contentType(), body.contentLength())).build()
        }.build()
        val api = SongsApi(server.url("/"), client)
        val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main") }.asCoroutineDispatcher()
        try {
            withContext(main) {
                api.config()
                api.me()
                runCatching { api.me() }
            }
        } finally {
            main.close(); server.shutdown()
        }
        assertTrue("no reads recorded", readers.isNotEmpty())
        assertTrue("read on the caller's thread: $readers", readers.none { it.startsWith("fake-main") })
    }
}
