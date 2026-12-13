package com.xingkong3027.zhendu

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val Scan = 1
private const val Result = 2
private class ProbeDisconnected : Exception()

internal class PacketProbe(private val context: Context, private val check: () -> Unit) {
    fun write(input: File, arguments: List<String>, output: File): File {
        // A new job can bind while the cancelled worker is still exiting.
        var retryUntil = 0L
        while (true) {
            try {
                return request(input, arguments, output)
            } catch (_: ProbeDisconnected) {
                check()
                val now = SystemClock.elapsedRealtime()
                if (retryUntil == 0L) retryUntil = now + 4000
                if (now >= retryUntil) {
                    throw EditorError("视频扫描进程已断开。", "The video scan process disconnected.")
                }
                Thread.sleep(40)
            }
        }
    }

    private fun request(input: File, arguments: List<String>, output: File): File {
        check()
        val completed = CountDownLatch(1)
        var responded = false
        var error: String? = null
        val response = Messenger(Handler(Looper.getMainLooper()) { message ->
            responded = !message.data.getBoolean("retry")
            error = message.data.getString("error")
            completed.countDown()
            true
        })
        val request = Bundle().apply {
            putString("input", input.absolutePath)
            putString("output", output.absolutePath)
            putStringArrayList("arguments", ArrayList(arguments))
        }
        val connection = object : ServiceConnection {
            @Volatile var submitted = false
            var abandoned = false

            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                synchronized(this) {
                    if (abandoned) return
                    try {
                        Messenger(binder).send(Message.obtain(null, Scan).apply { data = request; replyTo = response })
                        submitted = true
                    } catch (_: RemoteException) { completed.countDown() }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) = completed.countDown()
            override fun onBindingDied(name: ComponentName) = completed.countDown()
            override fun onNullBinding(name: ComponentName) = completed.countDown()
        }
        if (!context.bindService(Intent(context, PacketProbeService::class.java), connection, Context.BIND_AUTO_CREATE)) {
            throw EditorError("无法启动视频扫描。", "Could not start the video scan.")
        }
        try {
            val connectionDeadline = SystemClock.elapsedRealtime() + 2000
            while (!completed.await(25, TimeUnit.MILLISECONDS)) {
                check()
                if (!connection.submitted && SystemClock.elapsedRealtime() >= connectionDeadline) throw ProbeDisconnected()
            }
            check()
            if (!responded) throw ProbeDisconnected()
            error?.let {
                android.util.Log.w("ZhenDu", "Packet scan: ${it.takeLast(1000)}")
                throw EditorError("无法读取视频数据包。", "Could not read video packets.")
            }
            return output
        } finally {
            synchronized(connection) { connection.abandoned = true }
            context.unbindService(connection)
        }
    }
}

class PacketProbeService : Service() {
    private var active = false
    private val main = Handler(Looper.getMainLooper())
    private val endpoint = Messenger(Handler(Looper.getMainLooper(), ::receive))

    override fun onBind(intent: Intent): IBinder = endpoint.binder

    override fun onUnbind(intent: Intent): Boolean {
        // The private worker owns only this scan. FFprobe's packet loop does not poll for cancellation.
        if (active) Process.killProcess(Process.myPid())
        return false
    }

    private fun receive(message: Message): Boolean {
        if (message.what != Scan) return false
        val request = message.data
        val reply = message.replyTo
        if (active) {
            send(reply, null, retry = true)
            return true
        }
        active = true
        thread(name = "video-packet-scan") {
            val error = runCatching {
                probeToFile(File(checkNotNull(request.getString("input"))),
                    checkNotNull(request.getStringArrayList("arguments")),
                    File(checkNotNull(request.getString("output")))) {}
            }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
            main.post {
                active = false
                send(reply, error)
            }
        }
        return true
    }

    private fun send(reply: Messenger, error: String?, retry: Boolean = false) {
        runCatching { reply.send(Message.obtain(null, Result).apply {
            data = Bundle().apply { putString("error", error); putBoolean("retry", retry) }
        }) }
    }
}
