package com.even.g1

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the GATT connection to a single G1 temple arm: service discovery,
 * RX notifications, and a serialized TX write queue.
 */
internal class G1Arm(
    val side: ArmSide,
    val device: BluetoothDevice,
    private val writeWithResponse: Boolean,
    private val context: Context,
    private val scope: CoroutineScope,
    private val listener: Listener,
) : BluetoothGattCallback() {

    internal interface Listener {
        internal fun onInbound(arm: G1Arm, bytes: ByteArray)
        internal fun onDisconnected(arm: G1Arm)
    }

    private var gatt: BluetoothGatt? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var writeJob: Job? = null

    private val connectedDeferred = CompletableDeferred<Boolean>()
    private val servicesDiscovered = CompletableDeferred<Boolean>()
    private val mtuUpdated = CompletableDeferred<Int>()
    private var cccdWritten = CompletableDeferred<Boolean>()
    private val closing = AtomicBoolean(false)

    @Volatile
    var isConnected: Boolean = false
        private set

    private val writeQueue = Channel<ByteArray>(Channel.UNLIMITED)

    /** Establishes the GATT connection, discovers NUS, enables notifications, and sends 0x4D init. */
    suspend fun connect(timeoutMs: Long): Boolean {
        val g = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, this)
        } ?: return false
        gatt = g

        try {
            val connected = withTimeoutOrNull(timeoutMs) { connectedDeferred.await() }
            if (connected != true) return false

            if (g.discoverServices() == false) return false
            val discovered = withTimeoutOrNull(timeoutMs) { servicesDiscovered.await() }
            if (discovered != true) return false

            val service = g.getService(G1Uuids.NUS_SERVICE) ?: return false
            tx = service.getCharacteristic(G1Uuids.NUS_TX) ?: return false
            val rxChar = service.getCharacteristic(G1Uuids.NUS_RX) ?: return false
            rx = rxChar

            g.requestMtu(247)
            withTimeoutOrNull(timeoutMs) { mtuUpdated.await() }

            cccdWritten = CompletableDeferred()
            val ccc = rxChar.getDescriptor(G1Uuids.CCC_DESCRIPTOR)
            if (ccc == null || !g.setCharacteristicNotification(rxChar, true)) return false
            if (ccc != null) {
                val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(ccc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                        BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(ccc)
                }
                if (!ok) return false
                val written = withTimeoutOrNull(timeoutMs) { cccdWritten.await() }
                if (written != true) return false
            }

            writeJob = scope.launch {
                for (data in writeQueue) {
                    performWrite(g, tx ?: break, data)
                }
            }

            performWrite(g, tx!!, G1Protocol.buildInitPacket())
            isConnected = true
            return true
        } catch (t: Throwable) {
            closeGatt()
            return false
        }
    }

    fun disconnect() {
        if (!closing.compareAndSet(false, true)) return
        isConnected = false
        writeJob?.cancel()
        writeQueue.close()
        closeGatt()
    }

    private fun closeGatt() {
        isConnected = false
        try {
            gatt?.disconnect()
        } catch (_: Throwable) {
        }
        try {
            gatt?.close()
        } catch (_: Throwable) {
        }
        gatt = null
    }

    /** Queues a packet on the serialized write queue. */
    fun enqueueWrite(data: ByteArray) {
        if (!isConnected) return
        writeQueue.trySend(data)
    }

    /**
     * Requests a BLE connection parameter update, e.g. `CONNECTION_PRIORITY_HIGH`
     * for bulk transfers (bitmap streaming) and `CONNECTION_PRIORITY_BALANCED` after.
     */
    fun setConnectionPriority(priority: Int): Boolean = try {
        gatt?.requestConnectionPriority(priority) ?: false
    } catch (_: Throwable) {
        false
    }

    private suspend fun performWrite(g: BluetoothGatt, char: BluetoothGattCharacteristic, data: ByteArray) {
        val writeType =
            if (writeWithResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE

        val queued: Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(char, data, writeType)
        } else {
            @Suppress("DEPRECATION")
            run {
                char.writeType = writeType
                char.value = data
                if (g.writeCharacteristic(char)) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE
            }
        }
        if (queued != BluetoothGatt.GATT_SUCCESS) {
            return
        }

        if (writeWithResponse) {
            withTimeoutOrNull(1000) {
                suspendCancellableCoroutine<Int> { cont ->
                    pendingWrite = { status -> cont.resume(status) }
                    cont.invokeOnCancellation { pendingWrite = null }
                }
            }
        }
    }

    private var pendingWrite: ((Int) -> Unit)? = null

    // ------------------------------------------------------------------
    // BluetoothGattCallback
    // ------------------------------------------------------------------

    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
        when (newState) {
            BluetoothProfile.STATE_CONNECTED -> {
                isConnected = true
                connectedDeferred.complete(true)
            }

            BluetoothProfile.STATE_DISCONNECTED -> {
                val wasConnected = isConnected
                isConnected = false
                if (!connectedDeferred.isCompleted) {
                    connectedDeferred.complete(false)
                }
                if (!closing.get() && wasConnected) {
                    listener.onDisconnected(this)
                }
            }
        }
        if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
            if (!connectedDeferred.isCompleted) connectedDeferred.complete(false)
        }
    }

    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
        servicesDiscovered.complete(status == BluetoothGatt.GATT_SUCCESS)
    }

    override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
        mtuUpdated.complete(mtu)
    }

    override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        if (descriptor.uuid == G1Uuids.CCC_DESCRIPTOR) {
            cccdWritten.complete(status == BluetoothGatt.GATT_SUCCESS)
        }
    }

    override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
        val cb = pendingWrite
        pendingWrite = null
        cb?.invoke(status)
    }

    override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        if (characteristic.uuid == G1Uuids.NUS_RX) {
            listener.onInbound(this, value)
        }
    }

    override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            if (characteristic.uuid == G1Uuids.NUS_RX) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                listener.onInbound(this, value)
            }
        }
    }
}
