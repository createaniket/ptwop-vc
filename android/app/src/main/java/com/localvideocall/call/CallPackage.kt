package com.localvideocall.call

import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider
import com.facebook.react.uimanager.ViewManager
import com.localvideocall.call.view.CallVideoViewManager
import com.localvideocall.specs.NativeVideoCallSpec

/** Registers the VideoCall TurboModule and the CallVideoView Fabric component. */
class CallPackage : BaseReactPackage() {

  override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
    if (name == NativeVideoCallSpec.NAME) VideoCallModule(reactContext) else null

  override fun getReactModuleInfoProvider(): ReactModuleInfoProvider =
    ReactModuleInfoProvider {
      mapOf(
        NativeVideoCallSpec.NAME to
          ReactModuleInfo(
            name = NativeVideoCallSpec.NAME,
            className = NativeVideoCallSpec.NAME,
            canOverrideExistingModule = false,
            needsEagerInit = false,
            isCxxModule = false,
            isTurboModule = true,
          ),
      )
    }

  override fun createViewManagers(reactContext: ReactApplicationContext): List<ViewManager<in Nothing, in Nothing>> =
    listOf(CallVideoViewManager())
}
