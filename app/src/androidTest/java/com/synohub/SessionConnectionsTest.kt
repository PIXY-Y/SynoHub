package com.synohub

import android.os.Looper
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.net.*
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

class SessionConnectionsTest {
    @Test fun signingOutFromMainClosesAnActualIdleConnectionOffMain() = runBlocking {
        val onMain = AtomicBoolean(true)
        val sockets = object : SocketFactory() {
            override fun createSocket(): Socket = object : Socket() {
                override fun close() { onMain.set(Looper.myLooper() == Looper.getMainLooper()); super.close() }
            }
            override fun createSocket(h:String,p:Int)=Socket(h,p)
            override fun createSocket(h:String,p:Int,l:InetAddress,n:Int)=Socket(h,p,l,n)
            override fun createSocket(h:InetAddress,p:Int)=Socket(h,p)
            override fun createSocket(h:InetAddress,p:Int,l:InetAddress,n:Int)=Socket(h,p,l,n)
        }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            val http=OkHttpClient.Builder().socketFactory(sockets).build()
            val target=server.url("/fixture")
            withContext(Dispatchers.IO){http.newCall(Request.Builder().url(target).build()).execute().use { it.body!!.string() }}
            assertTrue(http.connectionPool.idleConnectionCount()>0)
            withContext(Dispatchers.Main){closeSessionConnections(http)}
            assertFalse(onMain.get())
            assertEquals(0,http.connectionPool.idleConnectionCount())
        }
    }
}
