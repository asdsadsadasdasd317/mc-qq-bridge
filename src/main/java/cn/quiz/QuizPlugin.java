package cn.quiz;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class QuizPlugin extends JavaPlugin implements Listener {

    private static final long INTERVAL_TICKS = 20L * 60 * 5;
    private static final BigDecimal REWARD = BigDecimal.valueOf(20);

    private Object economy;
    private BukkitTask timerTask;

    private boolean active = false;
    private List<String> currentAnswers;
    private String currentQuestion;

    private final List<QuizEntry> questions = new ArrayList<>();

    private static class QuizEntry {
        final String question;
        final List<String> answers;
        QuizEntry(String q, List<String> a) { this.question = q; this.answers = a; }
    }

    @Override
    public void onEnable() {
        loadQuestions();
        if (questions.isEmpty()) {
            getLogger().severe("questions.yml 为空或未找到，插件禁用。");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        if (!setupEconomy()) {
            getLogger().severe("未找到 VaultUnlocked / Vault Economy 服务，插件禁用。");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("quiz").setExecutor((sender, command, label, args) -> {
            if (!sender.hasPermission("quiz.admin")) {
                sender.sendMessage("你没有权限。");
                return true;
            }
            forceQuiz();
            sender.sendMessage(Component.text("已强制出题并重置计时。", NamedTextColor.GREEN));
            return true;
        });
        startTimer();
        getLogger().info("QuizPlugin 已启用，共 " + questions.size() + " 道题。");
    }

    private void loadQuestions() {
        questions.clear();
        try (InputStream in = getResource("questions.yml")) {
            if (in == null) {
                getLogger().warning("jar 内未找到 questions.yml");
                return;
            }
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            List<?> list = cfg.getList("questions");
            if (list == null) return;
            for (Object obj : list) {
                if (obj instanceof Map<?, ?> map) {
                    Object qObj = map.get("question");
                    Object aObj = map.get("answers");
                    if (qObj == null || !(aObj instanceof List<?> ansList)) continue;
                    List<String> answers = new ArrayList<>();
                    for (Object a : ansList) {
                        if (a != null) answers.add(a.toString().trim());
                    }
                    if (!answers.isEmpty()) {
                        questions.add(new QuizEntry(qObj.toString(), answers));
                    }
                }
            }
        } catch (Exception ex) {
            getLogger().warning("读取 questions.yml 失败: " + ex.getMessage());
        }
    }

    @Override
    public void onDisable() {
        if (timerTask != null) timerTask.cancel();
    }

    private boolean setupEconomy() {
        ServicesManager sm = getServer().getServicesManager();
        for (Class<?> serviceClass : sm.getKnownServices()) {
            String name = serviceClass.getName();
            if (name.equals("net.milkbowl.vault2.economy.Economy")
                    || name.equals("net.milkbowl.vault.economy.Economy")) {
                RegisteredServiceProvider rsp = sm.getRegistration(serviceClass);
                if (rsp != null && rsp.getProvider() != null) {
                    economy = rsp.getProvider();
                    getLogger().info("已挂接经济服务: " + name);
                    return true;
                }
            }
        }
        return false;
    }

    private void startTimer() {
        if (timerTask != null) timerTask.cancel();
        timerTask = Bukkit.getScheduler().runTaskTimer(this, this::forceQuiz, INTERVAL_TICKS, INTERVAL_TICKS);
    }

    private void forceQuiz() {
        if (timerTask != null) timerTask.cancel();
        startTimer();
        if (questions.isEmpty()) return;
        QuizEntry e = questions.get((int) (Math.random() * questions.size()));
        currentQuestion = e.question;
        currentAnswers = e.answers;
        active = true;
        Bukkit.broadcast(Component.text("服务器：", NamedTextColor.WHITE)
                .append(Component.text(currentQuestion, NamedTextColor.GREEN)));
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        if (!active || currentAnswers == null) return;
        Player player = event.getPlayer();
        String message = PlainTextComponentSerializer.plainText()
                .serialize(event.message()).trim();
        boolean matched = false;
        for (String ans : currentAnswers) {
            if (message.equalsIgnoreCase(ans)) { matched = true; break; }
        }
        if (!matched) return;

        active = false;
        currentAnswers = null;
        currentQuestion = null;

        boolean ok = pay(player);
        Bukkit.getScheduler().runTask(this, () -> {
            Bukkit.broadcast(Component.text("服务器：", NamedTextColor.WHITE)
                    .append(Component.text("恭喜 " + player.getName() + " 回答正确！", NamedTextColor.GREEN)));
            if (!ok) {
                getLogger().warning("给 " + player.getName() + " 发放金币失败。");
            }
        });
    }

    private boolean pay(Player player) {
        if (economy == null) return false;
        Class<?> clazz = economy.getClass();
        UUID uuid = player.getUniqueId();
        double rewardDouble = REWARD.doubleValue();

        for (Method m : clazz.getMethods()) {
            String name = m.getName();
            Class<?>[] p = m.getParameterTypes();

            if (name.equals("deposit")) {
                // Vault2: deposit(String pluginName, UUID accountID, BigDecimal amount)
                if (p.length == 3 && p[0] == String.class && p[1] == UUID.class) {
                    Object amt = (p[2] == BigDecimal.class) ? REWARD : rewardDouble;
                    try {
                        Object resp = m.invoke(economy, getName(), uuid, amt);
                        return isSuccess(resp);
                    } catch (Exception ignored) {}
                }
                // Vault2: deposit(UUID accountID, BigDecimal amount)
                if (p.length == 2 && p[0] == UUID.class) {
                    Object amt = (p[1] == BigDecimal.class) ? REWARD : rewardDouble;
                    try {
                        Object resp = m.invoke(economy, uuid, amt);
                        return isSuccess(resp);
                    } catch (Exception ignored) {}
                }
            }
            // Vault1 兼容: depositPlayer(OfflinePlayer, double)
            if (name.equals("depositPlayer") && p.length == 2 && p[1] == double.class) {
                try {
                    Object resp = m.invoke(economy, player, rewardDouble);
                    return isSuccess(resp);
                } catch (Exception ignored) {}
            }
        }
        getLogger().warning("未找到匹配的 deposit 方法，经济类型: " + clazz.getName());
        return false;
    }

    private boolean isSuccess(Object resp) {
        if (resp == null) return false;
        if (resp instanceof Boolean b) return b;
        for (String methodName : new String[]{"transactionSuccess", "isSuccess"}) {
            try {
                Method m = resp.getClass().getMethod(methodName);
                Object r = m.invoke(resp);
                if (r instanceof Boolean b) return b;
            } catch (Exception ignored) {}
        }
        return true;
    }
}
