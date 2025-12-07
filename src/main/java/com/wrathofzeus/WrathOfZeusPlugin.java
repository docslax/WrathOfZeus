package com.wrathofzeus;

import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.weather.ThunderChangeEvent;

import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class WrathOfZeusPlugin extends JavaPlugin implements Listener {

    private final Random random = new Random();
    
    private ConfigurationSection eventToggles;

    // Config data
    private List<String> taunts;
    private List<String> alphaTaunts;

    private boolean enableAlphaTaunts;
    private boolean enableEventReactions;

    private int tauntMin;
    private int tauntMax;
    private int lightningDistance;
    private float thunderVolume;

    // Cooldowns
    private final Map<UUID, Long> joinTimestamps = new HashMap<>();
    private long lastEventTime = 0;
    private final Map<UUID, Long> recentDeaths = new HashMap<>();

    private FileConfiguration cfg;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        cfg = getConfig();
        loadConfigValues();
        Bukkit.getPluginManager().registerEvents(this, this);

        getLogger().info("⚡ WrathOfZeus v1.4 enabled — commands added!");

        startRandomTaunts();
    }

    private void loadConfigValues() {
        eventToggles = cfg.getConfigurationSection("event_reactions");
        if (eventToggles == null) {
            // fallback if missing
            eventToggles = cfg.createSection("event_reactions");
            eventToggles.set("join", true);
            eventToggles.set("quit", true);
            eventToggles.set("death", true);
            eventToggles.set("bed", true);
            eventToggles.set("portal", true);
            eventToggles.set("respawn", true);
            eventToggles.set("weather", true);
        }

        tauntMin = cfg.getInt("taunt_interval_min", 300);
        tauntMax = cfg.getInt("taunt_interval_max", 1800);

        lightningDistance = cfg.getInt("lightning_distance", 2);
        thunderVolume = (float) cfg.getDouble("thunder_volume", 15);

        enableEventReactions = cfg.getBoolean("enable_event_reactions", true);
        enableAlphaTaunts = cfg.getBoolean("enable_alpha_taunts", true);

        taunts = cfg.getStringList("taunts");
        alphaTaunts = cfg.getStringList("alpha_taunts");
    }

    private int randomIntervalTicks() {
        int seconds = tauntMin + random.nextInt(tauntMax - tauntMin + 1);
        return seconds * 20;
    }

    // -------------------------------------------------------------
    // EVENT MESSAGE HANDLER (reads from config.messages.<event>)
    // -------------------------------------------------------------
    private void handleEvent(Player p, String eventKey) {
        // Check config toggle for this specific event
        if (eventKey != null && eventToggles.contains(eventKey)) {
            if (!eventToggles.getBoolean(eventKey)) 
                return; // reaction disabled
        }

        // Check random event message lists first
        List<String> randomMessages = cfg.getStringList("messages." + eventKey + "_messages");
        if (randomMessages != null && !randomMessages.isEmpty()) {
            String msg = chooseRandomMessage(randomMessages);
            if (msg != null) {
                lastEventTime = System.currentTimeMillis();
                msg = msg.replace("%player%", p.getName());
                sendZeusMessage(msg);
                strikeNear(p);
                return;
            }
        }

        // fallback to the single-message config (if any)
        String msg = cfg.getString("messages." + eventKey, null);
        if (msg == null) return;

        lastEventTime = System.currentTimeMillis();
        msg = msg.replace("%player%", p.getName());
        sendZeusMessage(msg);
        strikeNear(p);
    }

    // -------------------------------------------------------------
    // EVENT LISTENERS
    // -------------------------------------------------------------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        e.setJoinMessage(null); // remove vanilla join message
        joinTimestamps.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        handleEvent(e.getPlayer(), "join");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        e.setQuitMessage(null); // remove vanilla quit message
        handleEvent(e.getPlayer(), "quit");
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();

        // mark death time
        recentDeaths.put(p.getUniqueId(), System.currentTimeMillis());

        // 50% chance to handle death here, 50% chance to defer to respawn
        if (random.nextBoolean()) {
            handleEvent(p, "death");
        }
    }

    @EventHandler
    public void onBed(PlayerBedEnterEvent e) {
        if (e.getBedEnterResult() == PlayerBedEnterEvent.BedEnterResult.OK)
            handleEvent(e.getPlayer(), "bed");
    }

    @EventHandler
    public void onPortal(PlayerPortalEvent e) {
        Location to = e.getTo();
        if (to == null) return;

        String eventKey = switch (to.getWorld().getEnvironment()) {
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> null;
        };

        if (eventKey != null) handleEvent(e.getPlayer(), eventKey);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        long now = System.currentTimeMillis();

        long deathTime = recentDeaths.getOrDefault(p.getUniqueId(), 0L);

        // Only consider death + respawn as a pair if within 3 seconds
        if (now - deathTime < 10000) {

            // Did the death event already run? If so, 50/50 chance to skip respawn.
            if (random.nextBoolean()) {
                return; // skip respawn event to avoid spam
            }
        }

        handleEvent(p, "respawn");
    }

    @EventHandler
    public void onWeatherChange(WeatherChangeEvent e) {
        if (!eventToggles.getBoolean("weather")) return;  // <-- FIX

        World world = e.getWorld();
        boolean toRain = e.toWeatherState();

        if (System.currentTimeMillis() - lastEventTime < 90000) return;

        if (toRain) {
            broadcastWeather("weather_rain_start", world);
        } else {
            broadcastWeather("weather_rain_stop", world);
        }
    }

    @EventHandler
    public void onThunderChange(ThunderChangeEvent e) {
        if (!eventToggles.getBoolean("weather")) return;  // <-- FIX

        World world = e.getWorld();
        boolean toThunder = e.toThunderState();

        if (System.currentTimeMillis() - lastEventTime < 90000) return;

        if (toThunder) {
            broadcastWeather("weather_thunder_start", world);
        } else {
            broadcastWeather("weather_thunder_stop", world);
        }
    }

    // -------------------------------------------------------------
    // RANDOM TAUNTS
    // -------------------------------------------------------------
    private void startRandomTaunts() {
        Bukkit.getScheduler().runTaskTimer(this, () -> {

            Collection<? extends Player> players = Bukkit.getOnlinePlayers();
            if (players.isEmpty()) return;

            long now = System.currentTimeMillis();

            if (now - lastEventTime < 60000) return;

            Player target = players.stream()
                    .skip(random.nextInt(players.size()))
                    .findFirst()
                    .orElse(null);

            if (target == null) return;

            long joined = joinTimestamps.getOrDefault(target.getUniqueId(), 0L);
            if (now - joined < 60000) return;

            List<String> all = new ArrayList<>(taunts);
            if (enableAlphaTaunts) all.addAll(alphaTaunts);
            if (all.isEmpty()) return;

            String msg = all.get(random.nextInt(all.size()));
            sendZeusMessage(msg);
            strikeNear(target);

        }, 20L * 120, randomIntervalTicks());
    }

    // -------------------------------------------------------------
    // COMMAND HANDLER
    // -------------------------------------------------------------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {

        if (!command.getName().equalsIgnoreCase("zeus")) return false;

        if (!(sender instanceof Player) && args.length == 0) {
            sender.sendMessage("Console must specify a subcommand.");
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(ChatColor.GOLD + "Zeus commands:");
            sender.sendMessage("/zeus reload");
            sender.sendMessage("/zeus smite <player>");
            sender.sendMessage("/zeus say <message>");
            sender.sendMessage("/zeus test");
            return true;
        }

        // -----------------------
        // /zeus reload
        // -----------------------
        if (args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            cfg = getConfig();
            loadConfigValues();
            sender.sendMessage(ChatColor.GREEN + "⚡ Zeus config reloaded.");
            return true;
        }

        // -----------------------
        // /zeus smite <player>
        // -----------------------
        if (args[0].equalsIgnoreCase("smite")) {
            if (args.length < 2) {
                sender.sendMessage("Usage: /zeus smite <player>");
                return true;
            }

            Player p = Bukkit.getPlayer(args[1]);
            if (p == null) {
                sender.sendMessage(ChatColor.RED + "Player not found.");
                return true;
            }

            sendZeusMessage(p.getName() + ", you have angered the heavens!");
            strikeNear(p);
            return true;
        }

        // -----------------------
        // /zeus say <message>
        // -----------------------
        if (args[0].equalsIgnoreCase("say")) {
            if (args.length < 2) {
                sender.sendMessage("Usage: /zeus say <message>");
                return true;
            }
            String msg = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            sendZeusMessage(msg);
            return true;
        }

        // -----------------------
        // /zeus test
        // -----------------------
        if (args[0].equalsIgnoreCase("test")) {
            if (sender instanceof Player p) {
                sendZeusMessage("Testing the wrath of Zeus…");
                strikeNear(p);
            } else {
                sender.sendMessage("Console cannot test lightning.");
            }
            return true;
        }

        return false;
    }

    // -------------------------------------------------------------
    // EFFECTS + MESSAGING
    // -------------------------------------------------------------
    private void sendZeusMessage(String msg) {
        String full = ChatColor.DARK_RED + "[⚡ " +
                ChatColor.GOLD + "Zeus" +
                ChatColor.DARK_RED + " ⚡] " +
                ChatColor.RED + msg;

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(full);  // chat channel, NOT system broadcast
        }
    }
    
    private void strikeNear(Player p) {
        Location base = p.getLocation();
        Location strike = base.clone().add(
                random.nextInt(lightningDistance * 2 + 1) - lightningDistance,
                0,
                random.nextInt(lightningDistance * 2 + 1) - lightningDistance
        );

        World w = p.getWorld();
        w.playSound(strike, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, thunderVolume, 1f);
        w.strikeLightningEffect(strike);
    }
    
    private void broadcastWeather(String key, World w) {
        if (!eventToggles.getBoolean("weather")) return; // prevent accidental calls

        String msg = cfg.getString("messages." + key, null);
        if (msg == null) return;

        lastEventTime = System.currentTimeMillis();
        sendZeusMessage(msg);

        if (key.equals("weather_thunder_start")) {
            for (Player p : w.getPlayers()) {
                strikeNear(p);
            }
        }
    }

    private String chooseRandomMessage(List<String> list) {
        if (list == null || list.isEmpty()) return null;
        return list.get(random.nextInt(list.size()));
    }
}
