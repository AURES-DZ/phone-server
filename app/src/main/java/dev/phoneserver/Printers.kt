package dev.phoneserver

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Android side of PRINT-R1: LAN probing of known private hosts, Bluetooth/USB device
 * inventory, and ESC/POS delivery. Every rule lives in [PrinterCore]; this class only
 * opens real sockets and reads real device lists - it never invents a printer.
 *
 * USB printing is deliberately NOT claimed: the app lists USB devices and asks Android
 * for permission, and a print request answers "not supported yet" until real hardware is
 * tested. Bluetooth uses the standard serial-port profile (SPP).
 */
class Printers(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("printers", Context.MODE_PRIVATE)

    fun saved(): List<PrinterCore.Printer> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_SAVED, "[]"))
        (0 until arr.length()).mapNotNull { PrinterCore.fromJson(arr.optJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun save(list: List<PrinterCore.Printer>) {
        prefs.edit().putString(KEY_SAVED, PrinterCore.listJson(list).toString()).apply()
    }

    fun status(): JSONObject = JSONObject()
        .put("saved", PrinterCore.listJson(saved()))
        .put("usb", usbDevices())
        .put("bluetooth", bluetoothDevices())
        .put("ports", JSONArray(PrinterCore.PORTS))
        .put("maxPayload", PrinterCore.MAX_PAYLOAD)
        .put("usbPrinting", false)

    fun add(name: String, kindText: String, address: String, port: Int): JSONObject {
        val kind = PrinterCore.Kind.parse(kindText) ?: return err("Unknown device type")
        val clean = address.trim()
        val parsed: Pair<String, Int> = when (kind) {
            PrinterCore.Kind.NETWORK -> {
                val raw = if (port in 1..65535 && !clean.contains(':')) "$clean:$port" else clean
                when (val v = PrinterCore.parseAddress(raw)) {
                    is PrinterCore.Verdict.Bad -> return err(v.reason)
                    is PrinterCore.Verdict.Ok -> v.address.host to v.address.port
                }
            }
            PrinterCore.Kind.BLUETOOTH -> {
                val mac = PrinterCore.parseMac(clean) ?: return err("Enter a Bluetooth address like AA:BB:CC:DD:EE:FF")
                mac to 1
            }
            PrinterCore.Kind.USB -> {
                if (clean.isEmpty()) return err("Pick a USB device")
                clean to 0
            }
        }
        val list = saved().toMutableList()
        if (list.any { it.kind == kind && it.address.equals(parsed.first, true) && it.port == parsed.second }) {
            return err("That device is already added")
        }
        val printer = PrinterCore.printer(
            "${kind.wire}-${System.currentTimeMillis().toString(36)}-${list.size}",
            name.trim().ifEmpty { parsed.first }, kind, parsed.first, parsed.second, PrinterCore.STATUS_SAVED,
        )
        list += printer
        save(list)
        return JSONObject().put("ok", true).put("printer", printer.json())
    }

    fun remove(id: String): JSONObject {
        val list = saved().filterNot { it.id == id }
        save(list)
        return JSONObject().put("ok", true).put("saved", PrinterCore.listJson(list))
    }

    /** Probes private LAN hosts on the printer ports; an open port is a candidate, not a printer. */
    fun discover(): List<PrinterCore.Printer> {
        val hosts = PrinterCore.probeHosts(lanHosts())
        val pool = Executors.newFixedThreadPool(8)
        val found = java.util.Collections.synchronizedList(mutableListOf<PrinterCore.Printer>())
        try {
            val jobs = hosts.flatMap { host ->
                PrinterCore.PORTS.map { port ->
                    pool.submit {
                        if (reachable(host, port)) {
                            found += PrinterCore.Printer(
                                "net-$host-$port", "$host:$port", PrinterCore.Kind.NETWORK,
                                host, port, PrinterCore.STATUS_FOUND,
                            )
                        }
                    }
                }
            }
            jobs.forEach { runCatching { it.get(5, TimeUnit.SECONDS) } }
        } finally {
            pool.shutdownNow()
        }
        return found.sortedWith(compareBy({ it.address }, { it.port }))
    }

    /** This phone's private IPv4 hosts, only /24-or-smaller interfaces. */
    fun lanHosts(): List<String> {
        val out = mutableListOf<String>()
        runCatching {
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val addr = ia.address as? Inet4Address ?: continue
                    if (!addr.isSiteLocalAddress) continue
                    if (ia.networkPrefixLength.toInt() < 24) continue
                    val base = addr.address.take(3).joinToString(".")
                    for (i in 1..254) out += "$base.$i"
                }
            }
        }
        return PrinterCore.probeHosts(out)
    }

    private fun reachable(host: String, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), 250) }
        true
    } catch (_: Exception) {
        false
    }

    fun test(id: String): JSONObject {
        val p = saved().firstOrNull { it.id == id } ?: return err("Unknown printer")
        val error = probe(p)
        return JSONObject().put("ok", error == null)
            .put("status", if (error == null) PrinterCore.STATUS_REACHABLE else PrinterCore.STATUS_ERROR)
            .put("error", error ?: JSONObject.NULL)
    }

    /** Opens and closes the real connection; sends nothing, so no paper is used. */
    private fun probe(p: PrinterCore.Printer): String? {
        if (p.kind == PrinterCore.Kind.USB) return "USB printing is not supported yet"
        return try {
            when (p.kind) {
                PrinterCore.Kind.NETWORK -> Socket().use { it.connect(InetSocketAddress(p.address, p.port), 1500) }
                PrinterCore.Kind.BLUETOOTH -> bluetoothSocket(p.address).use { it.connect() }
                PrinterCore.Kind.USB -> null
            }
            null
        } catch (e: SecurityException) {
            "Permission denied"
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    fun printText(id: String, text: String): JSONObject {
        val p = saved().firstOrNull { it.id == id } ?: return err("Unknown printer")
        if (text.isBlank()) return err("Nothing to print")
        val (payload, truncated) = PrinterCore.textReceipt(text)
        val error = send(p, payload)
        return JSONObject().put("ok", error == null)
            .put("bytes", payload.size).put("truncated", truncated)
            .put("error", error ?: JSONObject.NULL)
    }

    private fun send(p: PrinterCore.Printer, payload: ByteArray): String? {
        if (p.kind == PrinterCore.Kind.USB) return "USB printing is not supported yet"
        return try {
            when (p.kind) {
                PrinterCore.Kind.NETWORK -> Socket().use {
                    it.connect(InetSocketAddress(p.address, p.port), 1500)
                    it.getOutputStream().apply { write(payload); flush() }
                }
                PrinterCore.Kind.BLUETOOTH -> bluetoothSocket(p.address).use {
                    it.connect()
                    it.outputStream.apply { write(payload); flush() }
                }
                PrinterCore.Kind.USB -> null
            }
            null
        } catch (e: SecurityException) {
            "Permission denied"
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @SuppressLint("MissingPermission")
    private fun bluetoothSocket(mac: String): BluetoothSocket {
        val adapter = bluetoothAdapter() ?: throw IllegalStateException("No Bluetooth on this phone")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) throw SecurityException("BLUETOOTH_CONNECT")
        return adapter.getRemoteDevice(mac).createRfcommSocketToServiceRecord(UUID.fromString(SPP_UUID))
    }

    /** Bonded Bluetooth devices, with the honest reason when the list is unavailable. */
    @SuppressLint("MissingPermission")
    fun bluetoothDevices(): JSONObject {
        val adapter = bluetoothAdapter()
            ?: return JSONObject().put("available", false).put("reason", "no-bluetooth").put("devices", JSONArray())
        if (!adapter.isEnabled) return JSONObject().put("available", false).put("reason", "bluetooth-off").put("devices", JSONArray())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return JSONObject().put("available", false).put("reason", "bluetooth-permission").put("devices", JSONArray())
        val devices = JSONArray()
        runCatching {
            adapter.bondedDevices?.forEach { d ->
                devices.put(JSONObject().put("name", d.name ?: d.address).put("address", d.address)
                    .put("kind", "bluetooth").put("status", if (d.bondState == 12) "bonded" else "known"))
            }
        }
        return JSONObject().put("available", true).put("devices", devices)
    }

    fun usbDevices(): JSONArray {
        val usb = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return JSONArray()
        return JSONArray().apply {
            for ((name, d) in usb.deviceList) {
                put(JSONObject().put("name", name).put("address", name).put("kind", "usb")
                    .put("manufacturer", d.manufacturerName ?: "").put("product", d.productName ?: "")
                    .put("vendorId", d.vendorId).put("productId", d.productId)
                    .put("hasPermission", usb.hasPermission(d)))
            }
        }
    }

    /**
     * Asks Android for the USB permission (its own dialog). The result is observed by the
     * next status read, never assumed here.
     */
    fun requestUsb(name: String): JSONObject {
        val usb = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return err("No USB on this phone")
        val device = usb.deviceList[name] ?: return err("Unknown USB device")
        if (usb.hasPermission(device)) return JSONObject().put("ok", true).put("pending", false).put("granted", true)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(ACTION_USB_PERMISSION).setPackage(ctx.packageName), flags,
        )
        usb.requestPermission(device, pi)
        return JSONObject().put("ok", true).put("pending", true).put("granted", false)
            .put("message", "Android is asking; the device shows the answer on the next read")
    }

    private fun err(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

    companion object {
        const val KEY_SAVED = "saved"
        const val ACTION_USB_PERMISSION = "dev.phoneserver.USB_PERMISSION"
        const val SPP_UUID = "00001101-0000-1000-8000-00805F9B34FB"
    }
}
