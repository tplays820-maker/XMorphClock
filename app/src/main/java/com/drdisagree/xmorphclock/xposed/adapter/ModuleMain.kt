package com.drdisagree.xmorphclock.xposed

import com.drdisagree.xmorphclock.xposed.home.HomeClockContract
import com.drdisagree.xmorphclock.xposed.hook.HookEnv
import com.drdisagree.xmorphclock.xposed.launcher.LauncherModule
import com.drdisagree.xmorphclock.xposed.launcher.XosHomeDepth
import com.drdisagree.xmorphclock.xposed.systemui.SystemUiModule
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

class ModuleMain : XposedModule() {

    private var processName: String? = null

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        processName = param.processName
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (!param.isFirstPackage) return
        val packageName = param.packageName
        if (processName != null && processName != packageName) return
        when (packageName) {
            SystemUiModule.PACKAGE -> {
                HookEnv.init(this, param.classLoader)
                SystemUiModule.start()
            }

            in XosHomeDepth.PACKAGES -> {
                HookEnv.init(this, param.classLoader)
                XosHomeDepth.start()
            }

            in HomeClockContract.LAUNCHERS -> {
                HookEnv.init(this, param.classLoader)
                LauncherModule.start()
            }
        }
    }
}
