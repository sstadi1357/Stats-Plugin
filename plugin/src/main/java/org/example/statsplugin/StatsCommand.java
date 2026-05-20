package org.example.statsplugin;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * /statsplugin — registered via Paper's LifecycleEventManager from {@link StatsPlugin}.
 * Reports Spring context state, the WebSocket endpoint, active client count, and
 * live TPS/MSPT/player info so you can sanity-check the plugin from in-game.
 */
public final class StatsCommand implements BasicCommand {

    private final StatsPlugin plugin;

    public StatsCommand(StatsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(@NotNull CommandSourceStack source, @NotNull String[] args) {
        CommandSender sender = source.getSender();

        boolean springUp = plugin.isSpringRunning();
        boolean booting = plugin.isSpringBooting();
        int sessions = plugin.activeSessions();
        double[] tps = Bukkit.getTPS();
        double mspt = Bukkit.getAverageTickTime();
        int online = Bukkit.getOnlinePlayers().size();
        int max = Bukkit.getMaxPlayers();

        String springLabel = springUp ? "<green>running</green>"
                : booting ? "<yellow>booting...</yellow>"
                : "<red>down</red>";

        sender.sendRichMessage("<gold>=== StatsPlugin ===");
        sender.sendRichMessage("<gray>Spring context: " + springLabel);
        sender.sendRichMessage("<gray>WebSocket: <white>ws://" + plugin.boundHost() + ":" + plugin.boundPort() + "/ws/stats");
        sender.sendRichMessage("<gray>Active clients: <white>" + (sessions < 0 ? "n/a" : Integer.toString(sessions)));
        sender.sendRichMessage("<gray>TPS (1m/5m/15m): <white>" + fmt(tps[0]) + " / " + fmt(tps[1]) + " / " + fmt(tps[2]));
        sender.sendRichMessage("<gray>MSPT: <white>" + fmt(mspt) + " ms");
        sender.sendRichMessage("<gray>Players: <white>" + online + "/" + max);

        if (springUp && sessions >= 0) {
            sender.sendRichMessage("<green>Plugin looks healthy.");
        } else if (booting) {
            sender.sendRichMessage("<yellow>Spring is still booting — try again in a few seconds.");
        } else {
            sender.sendRichMessage("<red>Spring context is not up. Check the server log.");
        }
    }

    @Override
    public @Nullable String permission() {
        return "statsplugin.use";
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }
}
