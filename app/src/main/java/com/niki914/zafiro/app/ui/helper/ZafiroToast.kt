package com.niki914.zafiro.app.ui.helper

import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.business.application.ApplicationService
import com.niki914.zafiro.service.requireService

internal object ZafiroToast {
    private val mainHandler by lazy(LazyThreadSafetyMode.NONE) {
        Handler(Looper.getMainLooper())
    }

    private var activeToast: Toast? = null

    fun show(@StringRes resId: Int, duration: Int = Toast.LENGTH_SHORT) {
        runOnMainThread {
            runCatchingCancellable {
                val appService = requireService<ApplicationService>()
                val context = appService.getActivity() ?: appService.getApplication()
                val text = resolveLocalizedString(context, resId)
                showInternal(context, text, duration)
            }
        }
    }

    fun show(text: CharSequence, duration: Int = Toast.LENGTH_SHORT) {
        runOnMainThread {
            runCatchingCancellable {
                val appService = requireService<ApplicationService>()
                val context = appService.getActivity() ?: appService.getApplication()
                showInternal(context, text, duration)
            }
        }
    }

    private fun runOnMainThread(action: () -> Unit) {
        val mainLooper = Looper.getMainLooper() ?: return
        if (Looper.myLooper() == mainLooper) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    private fun showInternal(context: Context, text: CharSequence, duration: Int) {
        runCatchingCancellable {
            activeToast?.cancel()
            val toast = Toast.makeText(context.applicationContext, text, duration)
            activeToast = toast
            toast.show()
        }
    }

    private fun resolveLocalizedString(context: Context, @StringRes resId: Int): String {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return context.getString(resId)
        val targetLocale = locales[0] ?: return context.getString(resId)
        val config = Configuration(context.resources.configuration).apply {
            setLocale(targetLocale)
        }
        return context.createConfigurationContext(config).getString(resId)
    }
}
