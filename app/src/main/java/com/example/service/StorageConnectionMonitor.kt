package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat

/**
 * Monitors USB OTG device detach/attach and external media eject/unmount/mount broadcasts
 * so TrueBit can immediately checkpoint an active scan on disconnect and auto-resume on reconnect.
 */
class StorageConnectionMonitor(
    private val context: Context,
    private val onStorageDisconnected: (reason: String) -> Unit,
    private val onStorageReconnected: () -> Unit
) {
    private var isRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    onStorageDisconnected("USB device disconnected during scan")
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    onStorageReconnected()
                }
            }
        }
    }

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_UNMOUNTED,
                Intent.ACTION_MEDIA_BAD_REMOVAL,
                Intent.ACTION_MEDIA_REMOVED -> {
                    onStorageDisconnected("External storage was unmounted during scan")
                }
                Intent.ACTION_MEDIA_MOUNTED -> {
                    onStorageReconnected()
                }
            }
        }
    }

    fun startMonitoring() {
        if (isRegistered) return
        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        }
        val mediaFilter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addDataScheme("file")
        }

        runCatching {
            ContextCompat.registerReceiver(
                context,
                usbReceiver,
                usbFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
            ContextCompat.registerReceiver(
                context,
                mediaReceiver,
                mediaFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
            isRegistered = true
        }
    }

    fun stopMonitoring() {
        if (!isRegistered) return
        runCatching { context.unregisterReceiver(usbReceiver) }
        runCatching { context.unregisterReceiver(mediaReceiver) }
        isRegistered = false
    }
}
