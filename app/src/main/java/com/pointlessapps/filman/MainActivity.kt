package com.pointlessapps.filman

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.pointlessapps.filman.data.api.StreamApiLinkSource
import com.pointlessapps.filman.ui.components.TiwiToast
import com.pointlessapps.filman.ui.core.AppToaster
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.core.UiVariant
import com.pointlessapps.filman.ui.theme.TiwiTheme
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModel()
    private val streamApiLinkSource: StreamApiLinkSource by inject()

    private val _lastInteractionTime = MutableStateFlow(System.currentTimeMillis())
    val lastInteractionTime = _lastInteractionTime.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        streamApiLinkSource.wakeUp()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        observeUiVariant(splashScreen)
        UiVariant.update(intent?.getStringExtra(UiVariant.EXTRA))
        viewModel.initBackStack(Route.Home)
        viewModel.handleIntent(intent)

        setContent {
            val appLanguage by viewModel.appLanguage.collectAsState()
            val effectiveLanguage = remember(appLanguage) {
                viewModel.getEffectiveLanguage(appLanguage)
            }
            val effectiveLocale = remember(effectiveLanguage) {
                Locale.forLanguageTag(if (effectiveLanguage == "pl") "pl-PL" else "en-US")
            }

            LaunchedEffect(effectiveLocale) {
                Locale.setDefault(effectiveLocale)
            }

            var toastMessage by remember { mutableStateOf<TextValue?>(null) }

            LaunchedEffect(Unit) {
                viewModel.remotePlayEvent.collect { title ->
                    toastMessage = TextValue.StringResource(
                        com.pointlessapps.filman.core.ui.R.string.remote_playback_toast,
                        title,
                    )
                }
            }

            LaunchedEffect(Unit) {
                AppToaster.messages.collect { toastMessage = it }
            }

            val context = LocalContext.current
            val currentConfig = LocalConfiguration.current
            val localizedConfiguration = remember(effectiveLocale, currentConfig) {
                Configuration(currentConfig).apply {
                    setLocale(effectiveLocale)
                    setLayoutDirection(effectiveLocale)
                }
            }
            val localizedContext = remember(effectiveLocale, context) {
                val config = Configuration(context.resources.configuration).apply {
                    setLocale(effectiveLocale)
                    setLayoutDirection(effectiveLocale)
                }
                context.createConfigurationContext(config)
            }

            CompositionLocalProvider(
                LocalConfiguration provides localizedConfiguration,
                LocalContext provides localizedContext,
            ) {
                TiwiTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            TiwiApp(
                                viewModel = viewModel,
                                activity = this@MainActivity,
                                onTriggerAppUpdate = {
                                    viewModel.triggerAppUpdate(this@MainActivity)
                                },
                            )
                            toastMessage?.let { message ->
                                TiwiToast(
                                    message = message.asString(),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = MaterialTheme.spacing.large),
                                    onDismiss = { toastMessage = null },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Feeds the stored UI variant into [UiVariant]. The splash screen stays up until it has been
     * read (at most [UI_VARIANT_WAIT_MS]), so a user who chose XML never sees the Compose Home first.
     */
    private fun observeUiVariant(splashScreen: SplashScreen) {
        var loaded = false
        val start = SystemClock.uptimeMillis()
        splashScreen.setKeepOnScreenCondition {
            !loaded && SystemClock.uptimeMillis() - start < UI_VARIANT_WAIT_MS
        }
        lifecycleScope.launch {
            viewModel.useXmlLayouts.filterNotNull().collect {
                UiVariant.setSaved(it)
                loaded = true
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        UiVariant.update(intent.getStringExtra(UiVariant.EXTRA))
        viewModel.handleIntent(intent)
    }

    fun resetInteractionTime() {
        _lastInteractionTime.value = System.currentTimeMillis()
    }

    override fun onResume() {
        super.onResume()
        resetInteractionTime()
        viewModel.onResume()
        viewModel.checkForAppUpdate()
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        _lastInteractionTime.value = System.currentTimeMillis()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        _lastInteractionTime.value = System.currentTimeMillis()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        _lastInteractionTime.value = System.currentTimeMillis()
        return super.dispatchGenericMotionEvent(ev)
    }
}

private const val UI_VARIANT_WAIT_MS = 1_000L
