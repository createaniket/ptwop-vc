package com.localvideocall.call.util

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/** Network helpers: local IPv4 discovery, room IDs and input validation. */
object NetUtils {
  private const val ROOM_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
  private const val ID_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
  private val random = SecureRandom()

  data class LocalAddress(val ip: String, val iface: String)

  /** Six characters, no ambiguous glyphs (0/O, 1/I/L). */
  fun generateRoomId(length: Int = 6): String =
    buildString { repeat(length) { append(ROOM_ALPHABET[random.nextInt(ROOM_ALPHABET.length)]) } }

  fun randomId(length: Int = 12): String =
    buildString { repeat(length) { append(ID_ALPHABET[random.nextInt(ID_ALPHABET.length)]) } }

  fun normalizeRoomId(raw: String?): String = (raw ?: "").trim().uppercase()

  fun isValidRoomId(roomId: String): Boolean =
    roomId.length in 4..12 && roomId.all { it in 'A'..'Z' || it in '0'..'9' }

  fun isValidIPv4(ip: String): Boolean {
    val parts = ip.trim().split(".")
    if (parts.size != 4) return false
    return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() in 0..255 }
  }

  /**
   * IPv4 addresses this phone can be reached on from the LAN. Wi-Fi and hotspot interfaces come
   * first; cellular, VPN and loopback interfaces are skipped because a LAN peer can't reach them.
   */
  fun localIPv4Addresses(context: Context): List<LocalAddress> {
    val found = LinkedHashMap<String, LocalAddress>()
    try {
      val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
      for (ni in interfaces) {
        val usable = try { ni.isUp && !ni.isLoopback } catch (_: Exception) { false }
        if (!usable) continue
        val name = ni.name ?: ""
        if (SKIPPED_PREFIXES.any { name.startsWith(it) }) continue
        for (address in ni.inetAddresses.toList()) {
          if (address !is Inet4Address || address.isLoopbackAddress || address.isLinkLocalAddress) continue
          val ip = address.hostAddress ?: continue
          found.putIfAbsent(ip, LocalAddress(ip, name))
        }
      }
    } catch (_: Exception) {
      // Fall through to the ConnectivityManager fallback below.
    }
    if (found.isEmpty()) {
      try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = if (Build.VERSION.SDK_INT >= 23) cm.activeNetwork else null
        val props = network?.let { cm.getLinkProperties(it) }
        props?.linkAddresses?.forEach { la ->
          val a = la.address
          if (a is Inet4Address && !a.isLoopbackAddress) {
            val ip = a.hostAddress ?: return@forEach
            found.putIfAbsent(ip, LocalAddress(ip, props?.interfaceName ?: "network"))
          }
        }
      } catch (_: Exception) {
        // No usable network.
      }
    }
    return found.values.sortedWith(compareBy({ interfaceRank(it.iface) }, { if (isPrivate(it.ip)) 0 else 1 }))
  }

  private val SKIPPED_PREFIXES = listOf("rmnet", "ccmni", "pdp", "tun", "ppp", "dummy", "ipsec", "clat", "v4-")

  private fun interfaceRank(name: String): Int = when {
    name.startsWith("wlan") -> 0
    name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") -> 1
    name.startsWith("eth") -> 2
    else -> 3
  }

  private fun isPrivate(ip: String): Boolean {
    val p = ip.split(".").mapNotNull { it.toIntOrNull() }
    if (p.size != 4) return false
    return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
  }
}
