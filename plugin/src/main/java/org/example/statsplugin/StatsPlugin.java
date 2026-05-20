package org.example.statsplugin;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.logging.Level;
import java.util.logging.Logger;

public final class StatsPlugin extends JavaPlugin {

    private volatile ConfigurableApplicationContext springContext;
    private volatile Thread bootstrapThread;
    private String boundHost;
    private int boundPort;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        String host = getConfig().getString("server.host", "0.0.0.0");
        int port = getConfig().getInt("server.port", 8080);
        this.boundHost = host;
        this.boundPort = port;
        boolean authEnabled = getConfig().getBoolean("auth.enabled", false);
        String authUser = getConfig().getString("auth.username", "");
        String authPass = getConfig().getString("auth.password", "");
        long pushInterval = Math.max(1L, getConfig().getLong("push-interval-ticks", 20L));

        if (authEnabled) {
            getLogger().info("Basic auth is ENABLED (browsers cannot send WS auth headers; use a non-browser client or token proxy).");
        } else {
            getLogger().warning("Basic auth is DISABLED - the stats endpoint is open to anyone who can reach the port.");
        }

        // Spring + Jetty are chatty at INFO; keep Paper's console readable.
        Logger.getLogger("org.springframework").setLevel(Level.WARNING);
        Logger.getLogger("org.eclipse.jetty").setLevel(Level.WARNING);

        // Paper 26.x uses Brigadier exclusively — plugin.yml `commands:` is ignored.
        // Register through the LifecycleEventManager so the command is available
        // immediately, even while Spring is still bootstrapping in the background.
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register("statsplugin", "Show StatsPlugin status.",
                    java.util.List.of("statsp", "spstats"), new StatsCommand(this));
        });

        getLogger().info("Booting Spring + Jetty on background thread; this may take a few seconds...");

        ClassLoader pluginCl = getClassLoader();
        Thread t = new Thread(() -> bootSpring(pluginCl, host, port, authEnabled, authUser, authPass, pushInterval),
                "stats-spring-bootstrap");
        t.setDaemon(true);
        t.setContextClassLoader(pluginCl);
        this.bootstrapThread = t;
        t.start();
    }

    private void bootSpring(ClassLoader pluginCl, String host, int port,
                            boolean authEnabled, String authUser, String authPass,
                            long pushIntervalTicks) {
        ConfigurableApplicationContext ctx;
        try {
            ctx = new SpringApplicationBuilder(StatsApplication.class)
                    .resourceLoader(new DefaultResourceLoader(pluginCl))
                    .initializers(c -> {
                        c.getBeanFactory().registerSingleton("statsPlugin", this);
                        c.getBeanFactory().registerSingleton("javaPlugin", this);
                    })
                    .properties(
                            "server.address=" + host,
                            "server.port=" + port,
                            "spring.main.banner-mode=off",
                            "spring.main.log-startup-info=false",
                            "spring.main.register-shutdown-hook=false",
                            "logging.level.root=WARN",
                            "stats.auth.enabled=" + authEnabled,
                            "stats.auth.username=" + authUser,
                            "stats.auth.password=" + authPass
                    )
                    .registerShutdownHook(false)
                    .run();
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "Failed to start Spring Boot context", t);
            getServer().getScheduler().runTask(this,
                    () -> getServer().getPluginManager().disablePlugin(this));
            return;
        }
        this.springContext = ctx;

        // Bukkit API must be touched from the main server thread.
        getServer().getScheduler().runTask(this, () -> {
            if (!isEnabled()) return;
            StatsCollector collector = ctx.getBean(StatsCollector.class);
            getServer().getScheduler().runTaskTimer(this, collector::tick, pushIntervalTicks, pushIntervalTicks);
            getLogger().info(() -> "Stats WebSocket listening on ws://" + host + ":" + port + "/ws/stats");
        });
    }

    public String boundHost() { return boundHost; }
    public int boundPort() { return boundPort; }

    public boolean isSpringRunning() {
        ConfigurableApplicationContext ctx = springContext;
        return ctx != null && ctx.isActive();
    }

    public boolean isSpringBooting() {
        Thread b = bootstrapThread;
        return !isSpringRunning() && b != null && b.isAlive();
    }

    /** -1 means Spring isn't up yet. */
    public int activeSessions() {
        ConfigurableApplicationContext ctx = springContext;
        if (ctx == null || !ctx.isActive()) return -1;
        try {
            return ctx.getBean(StatsBroadcaster.class).activeSessionCount();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    @Override
    public void onDisable() {
        getServer().getScheduler().cancelTasks(this);
        Thread boot = this.bootstrapThread;
        if (boot != null && boot.isAlive()) {
            boot.interrupt();
            try { boot.join(2000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        ConfigurableApplicationContext ctx = this.springContext;
        if (ctx != null) {
            ClassLoader prev = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(getClassLoader());
            try {
                ctx.close();
            } catch (RuntimeException ignored) {
            } finally {
                Thread.currentThread().setContextClassLoader(prev);
                springContext = null;
            }
        }
    }
}
