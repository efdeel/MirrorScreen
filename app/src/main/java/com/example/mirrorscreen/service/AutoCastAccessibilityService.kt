package com.example.mirrorscreen.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoCastAccessibilityService : AccessibilityService() {

    companion object {
        fun isServiceEnabled(context: Context): Boolean {
            val expectedService = "${context.packageName}/${AutoCastAccessibilityService::class.java.canonicalName}"
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            return enabledServices.contains(expectedService)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val rootNode = rootInActiveWindow ?: return
        try {
            autoClickCastButton(rootNode)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun autoClickCastButton(node: AccessibilityNodeInfo) {
        val targetTexts = listOf(
            "Cast",
            "Start now",
            "Mulai sekarang",
            "Mulai",
            "Pancarkan",
            "Allow"
        )

        for (text in targetTexts) {
            val nodes = node.findAccessibilityNodeInfosByText(text)
            if (nodes != null && nodes.isNotEmpty()) {
                for (foundNode in nodes) {
                    if (clickNodeOrParent(foundNode)) {
                        return
                    }
                }
            }
        }

        // Recursive fallback traversal
        traverseAndClick(node)
    }

    private fun traverseAndClick(node: AccessibilityNodeInfo): Boolean {
        val nodeText = node.text?.toString() ?: node.contentDescription?.toString() ?: ""
        if (isCastText(nodeText)) {
            if (clickNodeOrParent(node)) return true
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (traverseAndClick(child)) return true
        }
        return false
    }

    private fun isCastText(text: String): Boolean {
        val lower = text.lowercase()
        return lower == "cast" || lower == "start now" || lower == "mulai sekarang" || lower == "pancarkan"
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return false
    }

    override fun onInterrupt() {}
}
