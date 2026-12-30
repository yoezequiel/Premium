package dev.premium;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Cuentas con login premium, en premium.yml. Se lee desde el hilo de red y el de pre-login. */
final class Store {
    enum State { PENDIENTE, CONFIRMADO }

    record Account(String name, State state, UUID premiumId, long since) {}

    private final Premium plugin;
    private final File file;
    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    Store(Premium plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "premium.yml");
        load();
    }

    static String key(String name) { return name.toLowerCase(Locale.ROOT); }

    Account get(String name) { return accounts.get(key(name)); }

    List<Account> all() { return new ArrayList<>(accounts.values()); }

    void pending(String name, UUID premiumId) {
        accounts.put(key(name), new Account(name, State.PENDIENTE, premiumId, System.currentTimeMillis()));
        save();
    }

    void confirm(String name, UUID premiumId) {
        Account old = get(name);
        if (old != null && old.state() == State.CONFIRMADO && premiumId.equals(old.premiumId())) return;
        accounts.put(key(name), new Account(name, State.CONFIRMADO, premiumId, System.currentTimeMillis()));
        save();
    }

    boolean remove(String name) {
        boolean removed = accounts.remove(key(name)) != null;
        if (removed) save();
        return removed;
    }

    private void load() {
        YamlConfiguration data = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = data.getConfigurationSection("cuentas");
        if (section == null) return;
        for (String k : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(k);
            if (s == null) continue;
            try {
                accounts.put(k, new Account(s.getString("nombre", k),
                        State.valueOf(s.getString("estado", "PENDIENTE")),
                        UUID.fromString(s.getString("uuid-premium", "")), s.getLong("desde")));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Cuenta inválida en premium.yml: " + k);
            }
        }
    }

    private synchronized void save() {
        YamlConfiguration data = new YamlConfiguration();
        for (Map.Entry<String, Account> e : accounts.entrySet()) {
            Account a = e.getValue();
            String p = "cuentas." + e.getKey() + ".";
            data.set(p + "nombre", a.name());
            data.set(p + "estado", a.state().name());
            data.set(p + "uuid-premium", a.premiumId().toString());
            data.set(p + "desde", a.since());
        }
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo guardar premium.yml: " + e.getMessage());
        }
    }
}
