package com.qqbridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

public class Storage {
    private static final String CODE_CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long CODE_TTL_MS = 5 * 60 * 1000L;

    private final JavaPlugin plugin;
    private final File bindingsFile;
    private final File codesFile;
    private final File queueFile;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    private final Map<String, BindEntry> bindings = new ConcurrentHashMap<>();
    private final Map<String, String> nameToOpenid = new ConcurrentHashMap<>();
    private final Map<String, CodeEntry> codes = new ConcurrentHashMap<>();
    private final Deque<String> queue = new ConcurrentLinkedDeque<>();
    private final Map<String, Deque<Long>> openidRate = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Long>> uuidRate = new ConcurrentHashMap<>();

    public static class BindEntry {
        public String playerName;
        public String uuid;
    }

    public static class CodeEntry {
        public String playerName;
        public String uuid;
        public long expireAt;
    }

    public Storage(JavaPlugin plugin) {
        this.plugin = plugin;
        File dir = new File(plugin.getDataFolder(), "data");
        if (!dir.exists()) dir.mkdirs();
        this.bindingsFile = new File(dir, "bindings.json");
        this.codesFile = new File(dir, "codes.json");
        this.queueFile = new File(dir, "queue.json");
        load();
    }

    private void load() {
        try {
            if (bindingsFile.exists()) {
                Type t = new TypeToken<Map<String, BindEntry>>() {}.getType();
                Map<String, BindEntry> data = gson.fromJson(new FileReader(bindingsFile, StandardCharsets.UTF_8), t);
                if (data != null) {
                    for (Map.Entry<String, BindEntry> e : data.entrySet()) {
                        if (e.getValue() != null && e.getValue().playerName != null) {
                            bindings.put(e.getKey(), e.getValue());
                            nameToOpenid.put(e.getValue().playerName.toLowerCase(Locale.ROOT), e.getKey());
                        }
                    }
                }
            }
            if (codesFile.exists()) {
                Type t = new TypeToken<Map<String, CodeEntry>>() {}.getType();
                Map<String, CodeEntry> data = gson.fromJson(new FileReader(codesFile, StandardCharsets.UTF_8), t);
                if (data != null) {
                    long now = System.currentTimeMillis();
                    data.forEach((k, v) -> {
                        if (v != null && v.expireAt > now) codes.put(k, v);
                    });
                }
            }
            if (queueFile.exists()) {
                Type t = new TypeToken<List<String>>() {}.getType();
                List<String> data = gson.fromJson(new FileReader(queueFile, StandardCharsets.UTF_8), t);
                if (data != null) queue.addAll(data);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("load storage error: " + e.getMessage());
        }
    }

    public synchronized void save() {
        try {
            try (FileWriter w = new FileWriter(bindingsFile, StandardCharsets.UTF_8)) {
                gson.toJson(bindings, w);
            }
            try (FileWriter w = new FileWriter(codesFile, StandardCharsets.UTF_8)) {
                gson.toJson(codes, w);
            }
            try (FileWriter w = new FileWriter(queueFile, StandardCharsets.UTF_8)) {
                gson.toJson(new ArrayList<>(queue), w);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("save storage error: " + e.getMessage());
        }
    }

    public boolean isPlayerBound(String playerName) {
        return playerName != null && nameToOpenid.containsKey(playerName.toLowerCase(Locale.ROOT));
    }

    public String getBoundName(String openid) {
        BindEntry e = bindings.get(openid);
        return e == null ? null : e.playerName;
    }

    public BindEntry getBoundEntry(String openid) {
        return bindings.get(openid);
    }

    public synchronized String getOrCreateCode(String playerName, UUID uuid) {
        long now = System.currentTimeMillis();
        String lower = playerName.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, CodeEntry> e : codes.entrySet()) {
            CodeEntry ce = e.getValue();
            if (ce != null && ce.playerName != null && ce.playerName.toLowerCase(Locale.ROOT).equals(lower)) {
                if (ce.expireAt > now) return e.getKey();
                codes.remove(e.getKey());
            }
        }
        String code;
        do {
            StringBuilder sb = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                sb.append(CODE_CHARS.charAt(RANDOM.nextInt(CODE_CHARS.length())));
            }
            code = sb.toString();
        } while (codes.containsKey(code));
        CodeEntry ce = new CodeEntry();
        ce.playerName = playerName;
        ce.uuid = uuid == null ? "" : uuid.toString();
        ce.expireAt = now + CODE_TTL_MS;
        codes.put(code, ce);
        save();
        return code;
    }

    public synchronized String bind(String openid, String code) {
        if (bindings.containsKey(openid)) return "ERR:ALREADY";
        if (code == null || code.isBlank()) return "ERR:INVALID";
        String key = code.trim().toUpperCase(Locale.ROOT);
        CodeEntry ce = codes.get(key);
        if (ce == null || ce.expireAt < System.currentTimeMillis()) {
            codes.remove(key);
            save();
            return "ERR:INVALID";
        }
        String lower = ce.playerName.toLowerCase(Locale.ROOT);
        if (nameToOpenid.containsKey(lower)) return "ERR:ALREADY";
        codes.remove(key);
        BindEntry entry = new BindEntry();
        entry.playerName = ce.playerName;
        entry.uuid = ce.uuid;
        bindings.put(openid, entry);
        nameToOpenid.put(lower, openid);
        save();
        return "OK:" + ce.playerName;
    }

    public synchronized String unbind(String openid, String b64Target) {
        BindEntry entry = bindings.get(openid);
        if (entry == null) return "ERR:NOT_BOUND";
        if (b64Target != null && !"-".equals(b64Target)) {
            try {
                String target = new String(Base64.getDecoder().decode(b64Target), StandardCharsets.UTF_8);
                if (!entry.playerName.equalsIgnoreCase(target)) return "ERR:MISMATCH";
            } catch (Exception e) {
                return "ERR:MISMATCH";
            }
        }
        bindings.remove(openid);
        nameToOpenid.remove(entry.playerName.toLowerCase(Locale.ROOT));
        save();
        return "OK:" + entry.playerName;
    }

    public boolean checkRateOpenid(String openid) {
        return checkRateMap(openid, openidRate);
    }

    public boolean checkRateUuid(UUID uuid) {
        return checkRateMap(uuid.toString(), uuidRate);
    }

    private <K> boolean checkRateMap(K key, Map<K, Deque<Long>> map) {
        long now = System.currentTimeMillis();
        Deque<Long> dq = map.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());
        synchronized (dq) {
            while (!dq.isEmpty() && now - dq.peekFirst() > 60_000L) dq.pollFirst();
            if (dq.size() >= 5) return false;
            dq.addLast(now);
            return true;
        }
    }

    public synchronized void enqueue(String msg) {
        queue.addLast(msg);
        if (queue.size() > 200) queue.pollFirst();
        save();
    }

    public synchronized String poll() {
        String msg = queue.pollFirst();
        if (msg != null) save();
        return msg;
    }
}
