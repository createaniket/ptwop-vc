package com.localvideocall.call.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Android NSD (mDNS / DNS-SD) for zero-typing discovery on the same Wi-Fi or hotspot.
 * The host advertises `_lvcall._tcp` with its room ID in a TXT record; the client browses,
 * resolves each service one at a time (older Android versions allow a single concurrent resolve)
 * and reports IP, port and room. Manual IP entry still works when multicast is blocked.
 */
class NsdHelper(context: Context, private val listener: Listener) {

  data class DiscoveredHost(
    val serviceName: String,
    val hostName: String,
    val ip: String,
    val port: Int,
    val roomId: String,
  )

  interface Listener {
    fun onHostFound(host: DiscoveredHost)
    fun onHostLost(serviceName: String)
    fun onDiscoveryStateChanged(active: Boolean, error: String?)
  }

  private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
  @Volatile private var registration: NsdManager.RegistrationListener? = null
  @Volatile private var discovery: NsdManager.DiscoveryListener? = null
  private val resolveQueue = ArrayDeque<NsdServiceInfo>()
  private var resolving = false
  private val lock = Any()

  // ---- Host ----

  fun register(port: Int, roomId: String, hostName: String) {
    unregister()
    val info =
      NsdServiceInfo().apply {
        serviceName = "LocalVideoCall-$roomId"
        serviceType = SERVICE_TYPE
        setPort(port)
        setAttribute(ATTR_ROOM, roomId)
        setAttribute(ATTR_NAME, hostName.take(40))
      }
    val listener =
      object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {
          Log.i(TAG, "Advertising ${serviceInfo?.serviceName} on port $port")
        }

        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
          Log.w(TAG, "NSD registration failed: $errorCode")
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
      }
    registration = listener
    try {
      nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    } catch (e: Exception) {
      registration = null
      Log.w(TAG, "registerService threw: ${e.message}")
    }
  }

  fun unregister() {
    val listener = registration ?: return
    registration = null
    try {
      nsd.unregisterService(listener)
    } catch (e: Exception) {
      Log.w(TAG, "unregisterService threw: ${e.message}")
    }
  }

  // ---- Client ----

  val isDiscovering: Boolean get() = discovery != null

  fun startDiscovery() {
    if (discovery != null) return
    val listener =
      object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String?) {
          this@NsdHelper.listener.onDiscoveryStateChanged(true, null)
        }

        override fun onDiscoveryStopped(serviceType: String?) {
          this@NsdHelper.listener.onDiscoveryStateChanged(false, null)
        }

        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
          if (discovery === this) discovery = null
          this@NsdHelper.listener.onDiscoveryStateChanged(false, "Discovery could not start (code $errorCode)")
        }

        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
          if (discovery === this) discovery = null
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
          if (serviceInfo == null) return
          if (serviceInfo.serviceType?.contains(SERVICE_LABEL) != true) return
          enqueueResolve(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
          serviceInfo?.serviceName?.let { this@NsdHelper.listener.onHostLost(it) }
        }
      }
    discovery = listener
    try {
      nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    } catch (e: Exception) {
      discovery = null
      this.listener.onDiscoveryStateChanged(false, "Discovery could not start: ${e.message}")
    }
  }

  fun stopDiscovery() {
    val listener = discovery ?: return
    discovery = null
    synchronized(lock) {
      resolveQueue.clear()
    }
    try {
      nsd.stopServiceDiscovery(listener)
    } catch (e: Exception) {
      Log.w(TAG, "stopServiceDiscovery threw: ${e.message}")
    }
    this.listener.onDiscoveryStateChanged(false, null)
  }

  fun release() {
    stopDiscovery()
    unregister()
  }

  private fun enqueueResolve(info: NsdServiceInfo) {
    synchronized(lock) {
      if (resolveQueue.none { it.serviceName == info.serviceName }) resolveQueue.addLast(info)
    }
    resolveNext()
  }

  @Suppress("DEPRECATION")
  private fun resolveNext() {
    val next =
      synchronized(lock) {
        if (resolving || discovery == null) {
          null
        } else {
          resolveQueue.removeFirstOrNull()?.also { resolving = true }
        }
      } ?: return
    try {
      nsd.resolveService(
        next,
        object : NsdManager.ResolveListener {
          override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
            Log.d(TAG, "Resolve failed for ${serviceInfo?.serviceName}: $errorCode")
            finishResolve()
          }

          override fun onServiceResolved(serviceInfo: NsdServiceInfo?) {
            serviceInfo?.let { toHost(it) }?.let { listener.onHostFound(it) }
            finishResolve()
          }
        },
      )
    } catch (e: Exception) {
      Log.w(TAG, "resolveService threw: ${e.message}")
      finishResolve()
    }
  }

  private fun finishResolve() {
    synchronized(lock) { resolving = false }
    resolveNext()
  }

  @Suppress("DEPRECATION")
  private fun toHost(info: NsdServiceInfo): DiscoveredHost? {
    val addresses: List<InetAddress> =
      if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
    val ip = (addresses.firstOrNull { it is Inet4Address } ?: return null).hostAddress ?: return null
    val attrs = info.attributes ?: emptyMap()
    val room =
      attrs[ATTR_ROOM]?.let { String(it, Charsets.UTF_8) }
        ?: info.serviceName?.substringAfter("LocalVideoCall-", "")?.takeIf { it.isNotEmpty() }
        ?: return null
    val name = attrs[ATTR_NAME]?.let { String(it, Charsets.UTF_8) } ?: info.serviceName ?: "Host"
    return DiscoveredHost(info.serviceName ?: name, name, ip, info.port, room.uppercase())
  }

  companion object {
    private const val TAG = "NsdHelper"
    private const val SERVICE_LABEL = "_lvcall"
    const val SERVICE_TYPE = "_lvcall._tcp"
    private const val ATTR_ROOM = "room"
    private const val ATTR_NAME = "name"
  }
}
