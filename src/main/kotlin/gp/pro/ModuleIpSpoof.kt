package gp.pro

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.features.misc.proxy.Proxy
import net.ccbluex.liquidbounce.features.misc.proxy.ProxyManager
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.client.notification

/**
 * IP伪装：通过用户配置的 SOCKS5 / HTTP 代理转发游戏连接，
 * 让服务器看到的是代理出口 IP 而不是本机 IP。
 *
 * 注意：只影响之后建立的连接，切换开关或修改代理后需要重新连接服务器。
 */
object ModuleIpSpoof : ClientModule("IpSpoof", ModuleCategories.MISC, disableOnQuit = false, hide = true) {

    internal enum class ProxyKind(override val tag: String) : Tagged {
        SOCKS5("SOCKS5"),
        HTTP("HTTP"),
    }

    internal var type by enumChoice("Type", ProxyKind.SOCKS5).onChanged {
        if (enabled) applyProxy()
    }
    internal var host by text("Host", "").onChanged {
        if (enabled) applyProxy()
    }
    internal var port by int("Port", 1080, 1..65535).onChanged {
        if (enabled) applyProxy()
    }
    internal var username by text("Username", "").onChanged {
        if (enabled) applyProxy()
    }
    internal var password by text("Password", "").onChanged {
        if (enabled) applyProxy()
    }
    internal var proxyDns by boolean("ProxyDns", true).onChanged {
        if (enabled) applyProxy()
    }
    internal var proxyResourcePacks by boolean("ProxyResourcePacks", true).onChanged {
        if (enabled) applyProxy()
    }
    private val notify by boolean("Notify", true)

    private fun buildProxy(): Proxy? {
        val address = host.trim()
        if (address.isEmpty()) return null

        val credentials = if (username.isNotEmpty() || password.isNotEmpty()) {
            Proxy.Credentials(username, password)
        } else {
            null
        }

        return Proxy(
            host = address,
            port = port,
            credentials = credentials,
            type = when (type) {
                ProxyKind.SOCKS5 -> Proxy.Type.SOCKS5
                ProxyKind.HTTP -> Proxy.Type.HTTP
            },
            proxyResourcePacks = proxyResourcePacks,
            proxyDns = proxyDns,
        )
    }

    private fun applyProxy() {
        if (!enabled) return
        ProxyManager.setOverrideProxy(buildProxy())
    }

    /**
     * 界面在非游戏界面（标题界面账号管理器）切换时不会触发 [onEnabled]，
     * 因此需要显式调用这里应用/清除覆盖代理。
     */
    internal fun applyOverride() {
        ProxyManager.setOverrideProxy(buildProxy())
    }

    internal fun clearOverride() {
        ProxyManager.setOverrideProxy(null)
    }

    override fun onEnabled() {
        val proxy = buildProxy()
        ProxyManager.setOverrideProxy(proxy)

        if (notify) {
            if (proxy == null) {
                notification(
                    "IpSpoof",
                    "未填写代理地址，当前仍为直连",
                    NotificationEvent.Severity.ERROR
                )
            } else {
                notification(
                    "IpSpoof",
                    "已启用 ${proxy.type ?: Proxy.Type.SOCKS5} 代理 ${proxy.host}:${proxy.port}（重新连接服务器后生效）",
                    NotificationEvent.Severity.INFO
                )
            }
        }
    }

    override fun onDisabled() {
        clearOverride()
        if (notify) {
            notification(
                "IpSpoof",
                "已关闭 IP 伪装，恢复直连（重新连接后生效）",
                NotificationEvent.Severity.INFO
            )
        }
    }

}
