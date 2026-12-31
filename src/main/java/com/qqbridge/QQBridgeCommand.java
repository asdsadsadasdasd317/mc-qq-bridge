package com.qqbridge;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class QQBridgeCommand implements CommandExecutor {
    private static final Pattern MONEY_PATTERN = Pattern.compile("(?m)^\\s*money\\s*:\\s*['\"]?([0-9.\\-]+)['\"]?");
    private static final Pattern PLAY_TIME_PATTERN = Pattern.compile("\"minecraft:play_time\"\\s*:\\s*(\\d+)");

    private final QQBridgePlugin plugin;

    public QQBridgeCommand(QQBridgePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage("ERR:ARGS");
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "poll" -> handlePoll(sender);
            case "bind" -> {
                if (args.length < 3) sender.sendMessage("ERR:INVALID");
                else sender.sendMessage(plugin.getStorage().bind(args[1], args[2]));
            }
            case "unbind" -> {
                if (args.length < 2) sender.sendMessage("ERR:ARGS");
                else sender.sendMessage(plugin.getStorage().unbind(args[1], args.length >= 3 ? args[2] : "-"));
            }
            case "info" -> {
                if (args.length < 2) sender.sendMessage("ERR:ARGS");
                else handleInfo(sender, args[1]);
            }
            case "say" -> {
                if (args.length < 3) sender.sendMessage("ERR:ARGS");
                else handleSay(sender, args[1], args[2]);
            }
            default -> sender.sendMessage("ERR:UNKNOWN");
        }
        return true;
    }

    private void handlePoll(CommandSender sender) {
        String msg = plugin.getStorage().poll();
        if (msg == null) {
            sender.sendMessage("NONE");
            return;
        }
        String b64 = Base64.getEncoder().encodeToString(msg.getBytes(StandardCharsets.UTF_8));
        sender.sendMessage("MSG:" + b64);
    }

    private void handleSay(CommandSender sender, String openid, String b64) {
        Storage.BindEntry entry = plugin.getStorage().getBoundEntry(openid);
        if (entry == null) {
            sender.sendMessage("ERR:NOT_BOUND");
            return;
        }
        if (!plugin.getStorage().checkRateOpenid(openid)) {
            sender.sendMessage("ERR:RATE");
            return;
        }
        String text;
        try {
            text = new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        } catch (Exception e) {
            sender.sendMessage("ERR:ARGS");
            return;
        }
        String line = entry.playerName + "：" + text;
        Component comp = Component.text(line);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(comp);
        }
        Bukkit.getConsoleSender().sendMessage(comp);
        sender.sendMessage("OK");
    }

    private void handleInfo(CommandSender sender, String openid) {
        Storage.BindEntry entry = plugin.getStorage().getBoundEntry(openid);
        if (entry == null) {
            sender.sendMessage("ERR:NOT_BOUND");
            return;
        }
        String money = getMoney(entry);
        long minutes = getPlayMinutes(entry);
        sender.sendMessage("OK:" + entry.playerName + "|" + money + "|" + minutes);
    }

    private String getMoney(Storage.BindEntry entry) {
        try {
            if (entry.uuid == null || entry.uuid.isBlank()) return "0";
            File f = new File(plugin.getDataFolder().getParentFile(), "Essentials/userdata/" + entry.uuid + ".yml");
            if (!f.exists()) return "0";
            String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            Matcher m = MONEY_PATTERN.matcher(content);
            if (!m.find()) return "0";
            double val = Double.parseDouble(m.group(1));
            if (Math.abs(val - Math.rint(val)) < 0.0001) return String.valueOf((long) Math.rint(val));
            return String.format("%.2f", val);
        } catch (Exception e) {
            return "0";
        }
    }

    private long getPlayMinutes(Storage.BindEntry entry) {
        try {
            Player online = Bukkit.getPlayerExact(entry.playerName);
            long ticks = -1;
            if (online != null) {
                try {
                    ticks = online.getStatistic(Statistic.valueOf("PLAY_ONE_TICK"));
                } catch (IllegalArgumentException ignored) {
                    try {
                        ticks = online.getStatistic(Statistic.valueOf("PLAY_ONE_MINUTE"));
                    } catch (Exception ignored2) {
                    }
                }
            }
            if (ticks >= 0) return ticks / 1200L;
            if (entry.uuid != null && !entry.uuid.isBlank()) {
                UUID uuid = UUID.fromString(entry.uuid);
                for (File worldDir : Bukkit.getWorldContainer().listFiles(File::isDirectory)) {
                    File statsFile = new File(worldDir, "stats/" + uuid + ".json");
                    if (statsFile.exists()) {
                        String content = Files.readString(statsFile.toPath(), StandardCharsets.UTF_8);
                        Matcher m = PLAY_TIME_PATTERN.matcher(content);
                        if (m.find()) {
                            return Long.parseLong(m.group(1)) / 1200L;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return 0L;
    }
}
