package dev.premium;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Premium extends JavaPlugin implements Listener, TabCompleter {
    private static final Pattern PROFILE = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F]{32})\".*?\"name\"\\s*:\\s*\"([^\"]+)\"",
            Pattern.DOTALL);
    private Store store;
    private Handshake handshake;
    private PacketListenerCommon registered;
    private final Set<UUID> autoLogin = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> confirming = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new Store(this);
        Nms nms;
        try {
            nms = new Nms();
        } catch (Throwable t) {
            getLogger().severe("Esta versión del servidor no es compatible (se necesita Minecraft 26.4+): " + t);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (getServer().getOnlineMode()) {
            getLogger().warning("El servidor está en online-mode=true: este plugin no hace falta.");
        }
        handshake = new Handshake(this, nms);
        registered = PacketEvents.getAPI().getEventManager().registerListener(handshake, PacketListenerPriority.LOWEST);
        getServer().getPluginManager().registerEvents(this, this);
        var command = getCommand("premium");
        command.setExecutor(this);
        command.setTabCompleter(this);
        getLogger().info("Login premium activo: " + store.all().size() + " cuenta(s).");
    }

    @Override
    public void onDisable() {
        if (registered != null) PacketEvents.getAPI().getEventManager().unregisterListener(registered);
    }

    Store store() { return store; }

    static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    // ---- Mensajes ----
    private Component msg(String key, String... pairs) {
        String text = getConfig().getString("mensajes." + key, key);
        for (int i = 0; i + 1 < pairs.length; i += 2) text = text.replace("{" + pairs[i] + "}", pairs[i + 1]);
        String prefix = getConfig().getString("mensajes.prefijo", "");
        return MiniMessage.miniMessage().deserialize(key.startsWith("kick-") ? text : prefix + text);
    }

    private void send(CommandSender to, String key, String... pairs) { to.sendMessage(msg(key, pairs)); }

    // ---- Login ----
    /** Antes que los demás plugins: el jugador premium conserva su UUID offline (y sus datos). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        Handshake.Attempt attempt = handshake.attempt(event.getName());
        if (attempt == null) return;
        UUID offline = offlineId(attempt.name);
        UUID mojang = event.getUniqueId();
        if (mojang.equals(offline)) return; // no pasó por la verificación online
        Store.Account account = store.get(attempt.name);
        if (account == null) return;
        if (account.state() == Store.State.CONFIRMADO && !mojang.equals(account.premiumId())) {
            // El nombre ahora pertenece a otra cuenta de Mojang.
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, msg("kick-otro-dueno"));
            getLogger().warning(attempt.name + ": la cuenta premium cambió de dueño (" + mojang + "). Acceso denegado.");
            return;
        }
        PlayerProfile profile = Bukkit.createProfile(offline, attempt.name);
        profile.setProperties(event.getPlayerProfile().getProperties()); // su skin
        event.setPlayerProfile(profile);
        attempt.verified = true;
        store.confirm(attempt.name, mojang);
        autoLogin.add(offline);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (!autoLogin.remove(p.getUniqueId())) return;
        // Después de SimpleLogin, que al entrar marca a todos como no logueados.
        if (setLoggedIn(p.getUniqueId())) {
            send(p, "auto-login");
            getLogger().info(p.getName() + " entró como premium (login automático).");
        }
    }

    private Map<UUID, Boolean> simpleLogin() {
        Plugin sl = getServer().getPluginManager().getPlugin("SimpleLogin");
        if (sl == null || !sl.isEnabled()) return null;
        try {
            Field f = sl.getClass().getField("loggedIn");
            @SuppressWarnings("unchecked") Map<UUID, Boolean> map = (Map<UUID, Boolean>) f.get(sl);
            return map;
        } catch (ReflectiveOperationException | ClassCastException e) {
            getLogger().warning("No se pudo acceder a SimpleLogin: " + e);
            return null;
        }
    }

    private boolean setLoggedIn(UUID id) {
        Map<UUID, Boolean> map = simpleLogin();
        if (map == null) return false;
        map.put(id, true);
        return true;
    }

    private boolean loggedIn(Player p) {
        Map<UUID, Boolean> map = simpleLogin();
        return map == null || Boolean.TRUE.equals(map.get(p.getUniqueId()));
    }

    // ---- Comandos ----
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase();
        if (sub.equals("admin")) {
            admin(sender, args);
            return true;
        }
        if (!(sender instanceof Player p)) {
            send(sender, "solo-jugadores");
            return true;
        }
        if (p.getName().startsWith(".")) {
            send(p, "bedrock");
            return true;
        }
        if (!loggedIn(p)) {
            send(p, "primero-login");
            return true;
        }
        Store.Account account = store.get(p.getName());
        switch (sub) {
            case "", "activar" -> {
                if (account != null && account.state() == Store.State.CONFIRMADO) {
                    send(p, "ya-activo");
                    return true;
                }
                confirming.put(p.getUniqueId(), System.currentTimeMillis());
                send(p, "aviso", "jugador", p.getName());
            }
            case "confirmar" -> {
                Long asked = confirming.remove(p.getUniqueId());
                if (asked == null || System.currentTimeMillis() - asked > 60_000) {
                    send(p, "aviso", "jugador", p.getName());
                    confirming.put(p.getUniqueId(), System.currentTimeMillis());
                    return true;
                }
                send(p, "comprobando");
                lookup(p.getName()).thenAccept(found -> Bukkit.getScheduler().runTask(this, () -> {
                    if (!p.isOnline()) return;
                    if (found == null) {
                        send(p, "no-existe");
                    } else if (found == LOOKUP_FAILED) {
                        send(p, "mojang-error");
                    } else {
                        store.pending(p.getName(), found);
                        getLogger().info(p.getName() + " activó el login premium (pendiente de verificar).");
                        p.kick(msg("kick-verificar"));
                    }
                }));
            }
            case "desactivar", "cracked", "off" -> {
                if (account == null) {
                    send(p, "no-activo");
                } else {
                    store.remove(p.getName());
                    send(p, "desactivado");
                    getLogger().info(p.getName() + " desactivó el login premium.");
                }
            }
            case "estado", "info" -> send(p, account == null ? "estado-no"
                    : account.state() == Store.State.CONFIRMADO ? "estado-si" : "estado-pendiente");
            default -> send(p, "ayuda");
        }
        return true;
    }

    private void admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("premium.admin")) {
            send(sender, "sin-permiso");
            return;
        }
        String action = args.length > 1 ? args[1].toLowerCase() : "";
        switch (action) {
            case "lista", "list" -> {
                List<Store.Account> all = store.all();
                send(sender, "admin-lista", "n", String.valueOf(all.size()));
                SimpleDateFormat date = new SimpleDateFormat("dd/MM/yyyy");
                for (Store.Account a : all) {
                    send(sender, "admin-linea", "jugador", a.name(), "estado", a.state().name().toLowerCase(),
                            "fecha", date.format(new Date(a.since())));
                }
            }
            case "quitar", "remove" -> {
                if (args.length < 3) {
                    send(sender, "admin-ayuda");
                } else if (store.remove(args[2])) {
                    send(sender, "admin-quitado", "jugador", args[2]);
                    getLogger().info(sender.getName() + " quitó el login premium de " + args[2] + ".");
                } else {
                    send(sender, "admin-no-esta", "jugador", args[2]);
                }
            }
            case "recargar", "reload" -> {
                reloadConfig();
                send(sender, "admin-recargado");
            }
            default -> send(sender, "admin-ayuda");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> base = new java.util.ArrayList<>(List.of("activar", "confirmar", "desactivar", "estado"));
            if (sender.hasPermission("premium.admin")) base.add("admin");
            return base.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("admin") && sender.hasPermission("premium.admin")) {
            return List.of("lista", "quitar", "recargar").stream().filter(s -> s.startsWith(args[1].toLowerCase())).toList();
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("quitar") && sender.hasPermission("premium.admin")) {
            return store.all().stream().map(Store.Account::name)
                    .filter(s -> s.toLowerCase().startsWith(args[2].toLowerCase())).toList();
        }
        return List.of();
    }

    // ---- Mojang ----
    private static final UUID LOOKUP_FAILED = new UUID(0, 0);

    /** UUID de la cuenta premium con ese nombre; null si no existe; LOOKUP_FAILED si Mojang no respondió. */
    private java.util.concurrent.CompletableFuture<UUID> lookup(String name) {
        String url = getConfig().getString("mojang-perfiles", "https://api.mojang.com/users/profiles/minecraft/{name}")
                .replace("{name}", name);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).handle((response, error) -> {
            if (error != null) return LOOKUP_FAILED;
            if (response.statusCode() == 404 || response.statusCode() == 204) return null;
            if (response.statusCode() != 200) return LOOKUP_FAILED;
            Matcher m = PROFILE.matcher(response.body());
            if (!m.find()) return null;
            if (!m.group(2).equalsIgnoreCase(name)) return null;
            String id = m.group(1);
            return UUID.fromString(id.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
        });
    }
}
