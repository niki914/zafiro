package com.niki914.xposed.runtime.runtime

import com.niki914.logging.Logger
import de.robv.android.xposed.callbacks.XC_LoadPackage

// WHY: installs one Runtime per host process; state is never shared across processes.
object RuntimeBootstrap {
    private const val LOG_TAG = "niki914_zafiro_RuntimeBootstrap"

    @Volatile
    private var runtime: Runtime? = null

    fun installIfNeeded(
        params: XC_LoadPackage.LoadPackageParam,
        create: () -> Runtime
    ): Runtime {
        runtime?.let {
            Logger.i(LOG_TAG, "runtime already installed in process=${params.processName}")
            return it
        }

        return synchronized(this) {
            runtime?.let {
                Logger.i(LOG_TAG, "runtime already installed in process=${params.processName}")
                return@synchronized it
            }

            create().also { created ->
                created.attach(params)
                runtime = created
                Logger.i(LOG_TAG, "runtime installed in process=${params.processName}")
            }
        }
    }
}