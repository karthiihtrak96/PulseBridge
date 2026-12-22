package com.pulsebridge.wear

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runtime-safe reflection bridge to Samsung Health Sensor SDK v1.4.x.
 *
 * Why reflection?
 * Samsung's license forbids redistributing `samsung-health-sensor-api-*.aar` inside repos.
 * This bridge lets PulseBridge compile and run cleanly right now, and automatically unlocks
 * live 500 Hz Lead-I ECG + 100 Hz green PPG capture on Galaxy Watch 8 the moment the user
 * places the official `.aar` into `wear/libs/` and rebuilds.
 */
class SamsungSensorSdkBridge(
    private val context: Context
) {
    enum class SdkState {
        AAR_MISSING,
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        ECG_UNSUPPORTED,
        POLICY_OR_DEV_MODE_ERROR,
        ERROR
    }

    data class EcgBatch(
        val ecgMv: List<Float>,
        val ppgGreen: List<Float>,
        val leadOff: Boolean
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceInstance: Any? = null
    private var ecgTracker: Any? = null
    private var ppgTracker: Any? = null
    private val isTracking = AtomicBoolean(false)

    @Volatile
    var state: SdkState = if (isSdkPresent()) SdkState.DISCONNECTED else SdkState.AAR_MISSING
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun isSdkPresent(): Boolean = runCatching {
        Class.forName(CLS_SERVICE)
        true
    }.getOrDefault(false)

    fun connect(
        hostActivity: Activity?,
        onStateChanged: (SdkState, String?) -> Unit
    ) {
        if (!isSdkPresent()) {
            state = SdkState.AAR_MISSING
            lastError = "Samsung Health Sensor SDK .aar not bundled in wear/libs/"
            onStateChanged(state, lastError)
            return
        }

        state = SdkState.CONNECTING
        lastError = null
        onStateChanged(state, null)

        runCatching {
            val serviceCls = Class.forName(CLS_SERVICE)
            val listenerCls = Class.forName(CLS_CONN_LISTENER)

            val connProxy = Proxy.newProxyInstance(
                listenerCls.classLoader,
                arrayOf(listenerCls)
            ) { _, method, args ->
                when (method.name) {
                    "onConnectionSuccess" -> {
                        val hasEcg = checkSupportsEcg()
                        if (hasEcg) {
                            state = SdkState.CONNECTED
                            lastError = null
                        } else {
                            state = SdkState.ECG_UNSUPPORTED
                            lastError = "ECG_ON_DEMAND not reported by Health Sensor Service"
                        }
                        mainHandler.post { onStateChanged(state, lastError) }
                    }
                    "onConnectionEnded" -> {
                        state = SdkState.DISCONNECTED
                        mainHandler.post { onStateChanged(state, "Connection ended") }
                    }
                    "onConnectionFailed" -> {
                        val ex = args?.firstOrNull()
                        val msg = ex?.toString() ?: "Unknown connection failure"
                        state = if (msg.contains("POLICY", ignoreCase = true) ||
                            msg.contains("2003") || msg.contains("AUTHORIZ", ignoreCase = true)
                        ) {
                            SdkState.POLICY_OR_DEV_MODE_ERROR
                        } else {
                            SdkState.ERROR
                        }
                        lastError = msg
                        if (ex != null && hostActivity != null) {
                            runCatching {
                                val hasRes = ex.javaClass.getMethod("hasResolution").invoke(ex) as? Boolean
                                if (hasRes == true) {
                                    ex.javaClass.getMethod("resolve", Activity::class.java)
                                        .invoke(ex, hostActivity)
                                }
                            }
                        }
                        mainHandler.post { onStateChanged(state, lastError) }
                    }
                }
                null
            }

            val ctor = serviceCls.getConstructor(listenerCls, Context::class.java)
            serviceInstance = ctor.newInstance(connProxy, context.applicationContext)
            serviceCls.getMethod("connectService").invoke(serviceInstance)
        }.onFailure { err ->
            Log.e(TAG, "Failed connecting Samsung Health Sensor SDK", err)
            state = SdkState.ERROR
            lastError = err.message ?: err.javaClass.simpleName
            onStateChanged(state, lastError)
        }
    }

    private fun checkSupportsEcg(): Boolean = runCatching {
        val svc = serviceInstance ?: return false
        val cap = svc.javaClass.getMethod("getTrackingCapability").invoke(svc) ?: return false
        val types = cap.javaClass.getMethod("getSupportHealthTrackerTypes").invoke(cap) as? List<*> ?: return false
        types.any { it.toString() == "ECG_ON_DEMAND" }
    }.getOrDefault(false)

    fun startEcgAndPpg(
        onBatch: (EcgBatch) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val svc = serviceInstance ?: run {
            onError("Sensor service not connected")
            return false
        }
        if (state != SdkState.CONNECTED) {
            onError(lastError ?: "Sensor SDK not ready ($state)")
            return false
        }

        return runCatching {
            val trackerTypeCls = Class.forName(CLS_TRACKER_TYPE)
            val ecgType = enumValue(trackerTypeCls, "ECG_ON_DEMAND")
            val ecgTrackerLocal = svc.javaClass
                .getMethod("getHealthTracker", trackerTypeCls)
                .invoke(svc, ecgType)
            ecgTracker = ecgTrackerLocal

            val ecgSetCls = Class.forName(CLS_VALUE_KEY_ECG)
            val keyLeadOff = ecgSetCls.getField("LEAD_OFF").get(null)
            val keyEcgMv = ecgSetCls.getField("ECG_MV").get(null)
            val keyEcgPpgGreen = runCatching { ecgSetCls.getField("PPG_GREEN").get(null) }.getOrNull()

            val eventListenerCls = Class.forName(CLS_EVENT_LISTENER)
            val valueKeyCls = Class.forName(CLS_VALUE_KEY)

            val ecgListenerProxy = Proxy.newProxyInstance(
                eventListenerCls.classLoader,
                arrayOf(eventListenerCls)
            ) { _, method, args ->
                when (method.name) {
                    "onDataReceived" -> {
                        val list = args?.firstOrNull() as? List<*> ?: return@newProxyInstance null
                        if (list.isEmpty()) return@newProxyInstance null
                        val ecgValues = ArrayList<Float>(list.size)
                        val ppgValues = ArrayList<Float>(list.size)
                        var leadOff = false
                        for (dp in list) {
                            dp ?: continue
                            val getVal = dp.javaClass.getMethod("getValue", valueKeyCls)
                            val lead = (getVal.invoke(dp, keyLeadOff) as? Number)?.toInt() ?: 0
                            // Per Samsung ECG Monitor sample: 0 = electrodes in contact, 5 = no contact
                            if (lead == 5) {
                                leadOff = true
                                continue
                            }
                            val mv = (getVal.invoke(dp, keyEcgMv) as? Number)?.toFloat() ?: continue
                            ecgValues.add(mv)
                            if (keyEcgPpgGreen != null) {
                                val ppg = (getVal.invoke(dp, keyEcgPpgGreen) as? Number)?.toFloat()
                                if (ppg != null && ppg != 0f) ppgValues.add(ppg)
                            }
                        }
                        onBatch(EcgBatch(ecgValues, ppgValues, leadOff))
                    }
                    "onError" -> {
                        val err = args?.firstOrNull()?.toString() ?: "Tracker error"
                        onError(err)
                    }
                }
                null
            }

            ecgTrackerLocal.javaClass
                .getMethod("setEventListener", eventListenerCls)
                .invoke(ecgTrackerLocal, ecgListenerProxy)

            // If EcgSet.PPG_GREEN is unavailable on this firmware/SDK, optionally start PPG_ON_DEMAND
            if (keyEcgPpgGreen == null) {
                runCatching {
                    startSeparatePpgOnDemand(svc, trackerTypeCls, eventListenerCls, valueKeyCls, onBatch)
                }.onFailure {
                    Log.w(TAG, "PPG_ON_DEMAND fallback unavailable: ${it.message}")
                }
            }

            isTracking.set(true)
            true
        }.getOrElse { err ->
            Log.e(TAG, "Failed to start ECG tracking", err)
            onError(err.message ?: err.javaClass.simpleName)
            false
        }
    }

    private fun startSeparatePpgOnDemand(
        svc: Any,
        trackerTypeCls: Class<*>,
        eventListenerCls: Class<*>,
        valueKeyCls: Class<*>,
        onBatch: (EcgBatch) -> Unit
    ) {
        val ppgTypeEnumCls = Class.forName(CLS_PPG_TYPE)
        val ppgOnDemand = enumValue(trackerTypeCls, "PPG_ON_DEMAND")
        val greenEnum = enumValue(ppgTypeEnumCls, "GREEN")
        val tracker = svc.javaClass
            .getMethod("getHealthTracker", trackerTypeCls, Set::class.java)
            .invoke(svc, ppgOnDemand, setOf(greenEnum))
        ppgTracker = tracker

        val ppgSetCls = Class.forName(CLS_VALUE_KEY_PPG)
        val keyGreen = ppgSetCls.getField("PPG_GREEN").get(null)

        val ppgListener = Proxy.newProxyInstance(
            eventListenerCls.classLoader,
            arrayOf(eventListenerCls)
        ) { _, method, args ->
            if (method.name == "onDataReceived") {
                val list = args?.firstOrNull() as? List<*> ?: return@newProxyInstance null
                val vals = ArrayList<Float>(list.size)
                for (dp in list) {
                    dp ?: continue
                    val v = (dp.javaClass.getMethod("getValue", valueKeyCls).invoke(dp, keyGreen) as? Number)?.toFloat()
                    if (v != null) vals.add(v)
                }
                if (vals.isNotEmpty()) onBatch(EcgBatch(emptyList(), vals, false))
            }
            null
        }
        tracker.javaClass.getMethod("setEventListener", eventListenerCls).invoke(tracker, ppgListener)
    }

    fun stopTracking() {
        isTracking.set(false)
        runCatching { ecgTracker?.javaClass?.getMethod("unsetEventListener")?.invoke(ecgTracker) }
        runCatching { ppgTracker?.javaClass?.getMethod("unsetEventListener")?.invoke(ppgTracker) }
        ecgTracker = null
        ppgTracker = null
    }

    fun disconnect() {
        stopTracking()
        runCatching { serviceInstance?.javaClass?.getMethod("disconnectService")?.invoke(serviceInstance) }
        serviceInstance = null
        if (isSdkPresent()) state = SdkState.DISCONNECTED
    }

    private fun enumValue(enumCls: Class<*>, name: String): Any {
        return enumCls.enumConstants?.first { (it as Enum<*>).name == name }
            ?: error("Enum constant $name not found in ${enumCls.name}")
    }

    companion object {
        private const val TAG = "SamsungSdkBridge"
        private const val CLS_SERVICE = "com.samsung.android.service.health.tracking.HealthTrackingService"
        private const val CLS_CONN_LISTENER = "com.samsung.android.service.health.tracking.ConnectionListener"
        private const val CLS_EVENT_LISTENER = "com.samsung.android.service.health.tracking.HealthTracker\$TrackerEventListener"
        private const val CLS_TRACKER_TYPE = "com.samsung.android.service.health.tracking.data.HealthTrackerType"
        private const val CLS_PPG_TYPE = "com.samsung.android.service.health.tracking.data.PpgType"
        private const val CLS_VALUE_KEY = "com.samsung.android.service.health.tracking.data.ValueKey"
        private const val CLS_VALUE_KEY_ECG = "com.samsung.android.service.health.tracking.data.ValueKey\$EcgSet"
        private const val CLS_VALUE_KEY_PPG = "com.samsung.android.service.health.tracking.data.ValueKey\$PpgSet"
    }
}
