package com.localvideocall.call.view

import com.facebook.react.module.annotations.ReactModule
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.ViewManagerDelegate
import com.facebook.react.uimanager.annotations.ReactProp
import com.facebook.react.viewmanagers.CallVideoViewManagerDelegate
import com.facebook.react.viewmanagers.CallVideoViewManagerInterface

/** Fabric view manager for specs/CallVideoViewNativeComponent.ts (codegen interface + delegate). */
@ReactModule(name = CallVideoViewManager.NAME)
class CallVideoViewManager :
  SimpleViewManager<CallVideoView>(),
  CallVideoViewManagerInterface<CallVideoView> {

  private val delegate: ViewManagerDelegate<CallVideoView> =
    CallVideoViewManagerDelegate<CallVideoView, CallVideoViewManager>(this)

  override fun getDelegate(): ViewManagerDelegate<CallVideoView> = delegate

  override fun getName(): String = NAME

  override fun createViewInstance(reactContext: ThemedReactContext): CallVideoView = CallVideoView(reactContext)

  @ReactProp(name = "streamType")
  override fun setStreamType(view: CallVideoView, value: String?) = view.setStreamType(value)

  @ReactProp(name = "mirror", defaultBoolean = false)
  override fun setMirror(view: CallVideoView, value: Boolean) = view.setMirrorEnabled(value)

  @ReactProp(name = "scaleMode")
  override fun setScaleMode(view: CallVideoView, value: String?) = view.setScaleMode(value)

  @ReactProp(name = "overlay", defaultBoolean = false)
  override fun setOverlay(view: CallVideoView, value: Boolean) = view.setOverlay(value)

  override fun onDropViewInstance(view: CallVideoView) {
    view.release()
    super.onDropViewInstance(view)
  }

  companion object {
    const val NAME = "CallVideoView"
  }
}
