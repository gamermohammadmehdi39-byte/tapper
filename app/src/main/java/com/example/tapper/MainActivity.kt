package com.example.tapper

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var toggle: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()

        status = TextView(this).apply { textSize = 15f }
        toggle = button("Show tap buttons") { onToggle() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(status)
        root.addView(button("1. Allow display over other apps") { openOverlaySettings() })
        root.addView(button("2. Enable Tapper accessibility service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(toggle)
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }

    private fun refresh() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = ClickerAccessibilityService.instance != null
        val running = OverlayService.running

        status.text = buildString {
            appendLine("Overlay permission: ${if (overlayOk) "granted" else "missing"}")
            appendLine("Accessibility service: ${if (a11yOk) "on" else "off"}")
            append("Tap buttons: ${if (running) "showing" else "hidden"}")
        }
        toggle.text = if (running) "Hide tap buttons" else "Show tap buttons"
    }

    private fun onToggle() {
        val intent = Intent(this, OverlayService::class.java)
        when {
            OverlayService.running -> stopService(intent)
            !Settings.canDrawOverlays(this) -> {
                Toast.makeText(this, "Grant overlay permission first", Toast.LENGTH_SHORT).show()
                openOverlaySettings()
            }
            ClickerAccessibilityService.instance == null -> {
                Toast.makeText(this, "Enable the accessibility service first", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            else -> ContextCompat.startForegroundService(this, intent)
        }
        status.postDelayed({ refresh() }, 300)
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }
}