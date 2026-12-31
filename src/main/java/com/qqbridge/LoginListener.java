package com.qqbridge;

import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

public class LoginListener implements Listener {
    private final QQBridgePlugin plugin;

    public LoginListener(QQBridgePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        String name = event.getName();
        if (plugin.getStorage().isPlayerBound(name)) {
            return;
        }
        String code = plugin.getStorage().getOrCreateCode(name, event.getUniqueId());
        String msg = "你还没有绑定账号，无法进入服务器\n"
                + "请加入QQ群：538521352\n"
                + "进群发送：@服务器群bot 绑定 " + code + "\n"
                + "验证码五分钟内有效，失效后请重新进入服务器";
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text(msg));
    }
}
