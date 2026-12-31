package com.qqbridge;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public class HudongCommand implements CommandExecutor {
    private final QQBridgePlugin plugin;

    public HudongCommand(QQBridgePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("只有玩家可以使用这个指令");
            return true;
        }
        if (args.length == 0) {
            player.sendMessage(Component.text("发送失败：内容不能为空").color(NamedTextColor.RED));
            return true;
        }
        if (!plugin.getStorage().isPlayerBound(player.getName())) {
            player.sendMessage(Component.text("发送失败：请先绑定账号").color(NamedTextColor.RED));
            return true;
        }
        if (!plugin.getStorage().checkRateUuid(player.getUniqueId())) {
            player.sendMessage(Component.text("发送失败：发言过快，每人每分钟最多5条").color(NamedTextColor.RED));
            return true;
        }
        String text = String.join(" ", args);
        if (text.length() > 120) text = text.substring(0, 120);
        plugin.getStorage().enqueue(player.getName() + "：" + text);
        player.sendMessage(Component.text("发送成功").color(NamedTextColor.GREEN));
        return true;
    }
}
