package io.github.qzrsa.dctranslate.ui

import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 框架连接的唯一入口：全局只注册一次监听，再把事件分发给当前的界面/服务。
 * （libxposed 的 service 1.x 没有反注册接口，重复注册会叠加回调。）
 */
object FrameworkClient {

    private val listeners = CopyOnWriteArrayList<XposedServiceHelper.OnServiceListener>()
    private var registered = false

    @Volatile
    var current: XposedService? = null
        private set

    fun add(listener: XposedServiceHelper.OnServiceListener) {
        ensureRegistered()
        listeners.addIfAbsent(listener)
        current?.let { listener.onServiceBind(it) }
    }

    fun remove(listener: XposedServiceHelper.OnServiceListener) {
        listeners.remove(listener)
    }

    private fun ensureRegistered() {
        if (registered) return
        synchronized(this) {
            if (registered) return
            registered = true
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    current = service
                    listeners.forEach { runCatching { it.onServiceBind(service) } }
                }

                override fun onServiceDied(service: XposedService) {
                    if (current === service) current = null
                    listeners.forEach { runCatching { it.onServiceDied(service) } }
                }
            })
        }
    }
}
