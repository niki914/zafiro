package a0.a0.a0.a0.a0.a0

import android.content.Context
import com.niki914.logging.Logger
import com.niki914.xposed.runtime.IXposed
import com.niki914.xposed.runtime.dynamic.DynamicDexLoader
import com.niki914.xposed.runtime.util.ContextHook
import com.niki914.zafiro.app.BuildConfig
import com.niki914.zafiro.mod.feat.AssistantTakeoverBootstrap
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class Entrance : IXposed() {
    companion object {
        private const val LOG_TAG = "niki914_zafiro_Entrance"
        private val scope by lazy { CoroutineScope(Dispatchers.Default + SupervisorJob()) }
    }

    override fun getTarget() = Target.all(mainProcessOnly = false)

    override fun onLoad(params: XC_LoadPackage.LoadPackageParam) {
        // WHY: Xposed-injected host processes skip App.onCreate, so debug logging gate must be registered here.
        Logger.setDebugProvider { BuildConfig.DEBUG }
        Logger.i(
            LOG_TAG,
            "onLoad process=${params.processName} package=${params.packageName}"
        )
        ContextHook(::bootstrap).onHook(params)
    }

    // WHY: 在 attachBaseContext 后同步装载，在 onLoad 同步等本回调会自死锁
    private fun bootstrap(context: Context, params: XC_LoadPackage.LoadPackageParam) {
        DynamicDexLoader.load(context, params, BuildConfig.APPLICATION_ID)
        AssistantTakeoverBootstrap.attach(context, params, scope)
    }
}
