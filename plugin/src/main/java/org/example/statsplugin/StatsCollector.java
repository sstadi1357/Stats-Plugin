package org.example.statsplugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;

@Component
public class StatsCollector {

    private final StatsBroadcaster broadcaster;
    private final ObjectMapper mapper;
    private final long pluginStartMs = System.currentTimeMillis();

    public StatsCollector(StatsBroadcaster broadcaster, ObjectMapper mapper) {
        this.broadcaster = broadcaster;
        this.mapper = mapper;
    }

    /** Runs on the main server thread (scheduled by StatsPlugin). */
    public void tick() {
        ObjectNode snapshot = buildSnapshot();
        broadcaster.publish(snapshot);
    }

    private ObjectNode buildSnapshot() {
        Server server = Bukkit.getServer();
        ObjectNode root = mapper.createObjectNode();

        root.put("timestamp", System.currentTimeMillis());
        root.put("uptimeMs", System.currentTimeMillis() - pluginStartMs);
        root.put("paperVersion", server.getVersion());
        root.put("minecraftVersion", server.getMinecraftVersion());

        ObjectNode health = root.putObject("health");
        double[] tps = server.getTPS();
        ArrayNode tpsArr = health.putArray("tps");
        for (double t : tps) tpsArr.add(round2(t));
        health.put("msptAverage", round2(server.getAverageTickTime()));

        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        long total = rt.totalMemory();
        long used = total - rt.freeMemory();
        health.put("heapUsedBytes", used);
        health.put("heapCommittedBytes", total);
        health.put("heapMaxBytes", max);
        health.put("processCpuLoad", round4(processCpuLoad()));
        health.put("systemCpuLoad", round4(systemCpuLoad()));
        health.put("availableProcessors", rt.availableProcessors());

        ObjectNode players = root.putObject("players");
        var online = server.getOnlinePlayers();
        players.put("online", online.size());
        players.put("max", server.getMaxPlayers());
        ObjectNode list = players.putObject("list");
        for (Player p : online) {
            ObjectNode pn = list.putObject(p.getUniqueId().toString());
            pn.put("name", p.getName());
            pn.put("ping", p.getPing());
            pn.put("world", p.getWorld().getName());
            Location loc = p.getLocation();
            pn.put("x", round2(loc.getX()));
            pn.put("y", round2(loc.getY()));
            pn.put("z", round2(loc.getZ()));
            pn.put("yaw", round2(loc.getYaw()));
            pn.put("pitch", round2(loc.getPitch()));
            pn.put("health", round2(p.getHealth()));
            AttributeInstance maxHealthAttr = p.getAttribute(Attribute.MAX_HEALTH);
            pn.put("maxHealth", round2(maxHealthAttr != null ? maxHealthAttr.getValue() : 20.0));
            pn.put("food", p.getFoodLevel());
            pn.put("level", p.getLevel());
            pn.put("xp", round4(p.getExp()));
            pn.put("gameMode", p.getGameMode().name());
            pn.put("op", p.isOp());
        }

        return root;
    }

    private static double processCpuLoad() {
        OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            return sun.getProcessCpuLoad();
        }
        return -1.0;
    }

    private static double systemCpuLoad() {
        OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
            return sun.getCpuLoad();
        }
        return -1.0;
    }

    private static double round2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return v;
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round4(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return v;
        return Math.round(v * 10000.0) / 10000.0;
    }
}
