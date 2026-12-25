package com.pointlessapps.filman.ui.core

import android.annotation.SuppressLint
import android.webkit.WebView

@SuppressLint("SetJavaScriptEnabled")
fun WebView.configureBrowserSession() {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
}
