package com.qqbridge;

import org.bukkit.plugin.java.JavaPlugin;

public class QQBridgePlugin extends JavaPlugin {
    private Storage storage;

    @Override
    public void onEnable() {
        storage = new Storage(this);
        getServer().getPluginManager().registerEvents(new LoginListener(this), this);
        if (getCommand("qqbridge") != null) {
            getCommand("qqbridge").setExecutor(new QQBridgeCommand(this));
        }
        if (getCommand("hudong") != null) {
            getCommand("hudong").setExecutor(new HudongCommand(this));
        }
        getLogger().info("MCQQBridge enabled.");
    }

    @Override
    public void onDisable() {
        if (storage != null) storage.save();
        getLogger().info("MCQQBridge disabled.");
    }

    public Storage getStorage() {
        return storage;
    }
}
