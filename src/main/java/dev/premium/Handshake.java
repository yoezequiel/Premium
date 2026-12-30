package dev.premium;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import io.netty.channel.Channel;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intercepta el saludo de login de las cuentas premium y lo pasa por la verificación online del
 * servidor. Las demás cuentas siguen el login offline normal (contraseña de SimpleLogin).
 */
final class Handshake implements PacketListener {
    /** Un login premium en curso. */
    static final class Attempt {
        final String name;
        volatile boolean verified;
        Attempt(String name) { this.name = name; }
    }

    private final Premium plugin;
    private final Nms nms;
    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    Handshake(Premium plugin, Nms nms) {
        this.plugin = plugin;
        this.nms = nms;
    }

    Attempt attempt(String name) { return attempts.get(Store.key(name)); }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Login.Client.LOGIN_START) return;
        WrapperLoginClientLoginStart hello = new WrapperLoginClientLoginStart(event);
        String name = hello.getUsername();
        if (name == null || name.startsWith(".") || plugin.store().get(name) == null) return;
        if (!(event.getUser().getChannel() instanceof Channel channel)) return;
        try {
            Object connection = channel.pipeline().get("packet_handler");
            Object listener = nms.helloListener(connection);
            // Fuera de lo esperado (otra versión, nombre inválido): login offline normal.
            if (listener == null || !nms.reasonableName(name)) return;
            UUID requested = hello.getPlayerUUID().orElse(null);
            Attempt attempt = new Attempt(name);
            attempts.put(Store.key(name), attempt);
            channel.closeFuture().addListener(f -> closed(attempt));
            nms.startKeyExchange(connection, listener, name, requested);
            event.setCancelled(true);
        } catch (Throwable t) {
            attempts.remove(Store.key(name));
            plugin.getLogger().severe("No se pudo iniciar el login premium de " + name
                    + "; entra con contraseña: " + t);
        }
    }

    /** La conexión se cerró: si no llegó a verificarse y estaba pendiente, se desactiva. */
    private void closed(Attempt attempt) {
        attempts.remove(Store.key(attempt.name), attempt);
        if (attempt.verified) return;
        Store.Account account = plugin.store().get(attempt.name);
        if (account == null) return;
        if (account.state() == Store.State.PENDIENTE) {
            plugin.store().remove(attempt.name);
            plugin.getLogger().info(attempt.name + " no pudo verificar su cuenta premium: se desactivó el login premium.");
        } else {
            plugin.getLogger().warning(attempt.name + " no pasó la verificación premium (cuenta no original o Mojang no respondió).");
        }
    }
}
