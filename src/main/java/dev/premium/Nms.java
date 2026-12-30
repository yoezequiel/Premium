package dev.premium;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.PublicKey;
import java.util.UUID;

/**
 * Acceso por reflexión al login del servidor (Minecraft 26.4, nombres de Mojang).
 *
 * <p>En modo offline el servidor nunca negocia claves. Para un jugador premium hacemos lo mismo que
 * hace {@code ServerLoginPacketListenerImpl.handleHello} en modo online: crear el intercambio de
 * claves y enviar {@code ClientboundKeyPacket}. Desde ahí el propio servidor cifra la conexión y
 * comprueba la sesión con Mojang, como en un servidor premium normal.
 */
final class Nms {
    private final Field packetListener;
    private final Class<?> loginListener;
    private final Field state, requestedUsername, requestedUuid, server, sessionKeyExchange;
    private final Object helloState, keyState;
    private final Method connectionPeerFactory, createServerSide, channelId, send;
    private final Method commonInfo, publicKey, salt, authenticationRequested;
    private final Method currentVersion, protocolVersion, reasonableName;
    private final Constructor<?> keyPacket;

    Nms() throws ReflectiveOperationException {
        Class<?> connection = Class.forName("net.minecraft.network.Connection");
        packetListener = field(connection, "packetListener");
        loginListener = Class.forName("net.minecraft.server.network.ServerLoginPacketListenerImpl");
        state = field(loginListener, "state");
        requestedUsername = field(loginListener, "requestedUsername");
        requestedUuid = field(loginListener, "requestedUuid");
        server = field(loginListener, "server");
        sessionKeyExchange = field(loginListener, "sessionKeyExchange");
        Class<?> stateEnum = state.getType();
        helloState = constant(stateEnum, "HELLO");
        keyState = constant(stateEnum, "KEY");

        Class<?> minecraftServer = Class.forName("net.minecraft.server.MinecraftServer");
        connectionPeerFactory = minecraftServer.getMethod("connectionPeerFactory");
        Class<?> exchange = Class.forName("net.minecraft.util.crypto.SessionKeyExchange");
        Class<?> factory = Class.forName("net.minecraft.util.crypto.SessionKeyExchange$ServerSideFactory");
        Class<?> channelIdType = Class.forName("io.netty.channel.ChannelId");
        createServerSide = factory.getMethod("createServerSide", channelIdType, String.class, int.class, boolean.class);
        channelId = connection.getMethod("channelId");
        Class<?> packet = Class.forName("net.minecraft.network.protocol.Packet");
        send = connection.getMethod("send", packet);
        commonInfo = exchange.getMethod("commonInfo");
        publicKey = exchange.getMethod("publicKey");
        Class<?> info = Class.forName("net.minecraft.util.crypto.SessionCommonInfo");
        salt = info.getMethod("salt");
        authenticationRequested = info.getMethod("authenticationRequested");
        currentVersion = Class.forName("net.minecraft.SharedConstants").getMethod("getCurrentVersion");
        protocolVersion = Class.forName("net.minecraft.WorldVersion").getMethod("protocolVersion");
        reasonableName = Class.forName("net.minecraft.util.StringUtil").getMethod("isReasonablePlayerName", String.class);
        keyPacket = Class.forName("net.minecraft.network.protocol.login.ClientboundKeyPacket")
                .getConstructor(long.class, String.class, PublicKey.class, boolean.class);
    }

    /** El listener de login de la conexión, o null si no está en la etapa de saludo. */
    Object helloListener(Object connection) throws ReflectiveOperationException {
        if (connection == null) return null;
        Object listener = packetListener.get(connection);
        if (listener == null || !loginListener.isInstance(listener)) return null;
        return state.get(listener) == helloState ? listener : null;
    }

    boolean reasonableName(String name) throws ReflectiveOperationException {
        return (boolean) reasonableName.invoke(null, name);
    }

    /** Lo mismo que handleHello en modo online. */
    void startKeyExchange(Object connection, Object listener, String name, UUID uuid) throws ReflectiveOperationException {
        requestedUuid.set(listener, uuid);
        requestedUsername.set(listener, name);
        int protocol = (int) protocolVersion.invoke(currentVersion.invoke(null));
        Object factory = connectionPeerFactory.invoke(server.get(listener));
        if (factory == null) throw new IllegalStateException("connectionPeerFactory es null");
        Object exchange = createServerSide.invoke(factory, channelId.invoke(connection), "server", protocol, true);
        sessionKeyExchange.set(listener, exchange);
        state.set(listener, keyState);
        Object info = commonInfo.invoke(exchange);
        Object packet = keyPacket.newInstance(salt.invoke(info), "server", publicKey.invoke(exchange),
                authenticationRequested.invoke(info));
        send.invoke(connection, packet);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Object constant(Class<?> enumType, String name) {
        for (Object c : enumType.getEnumConstants()) if (((Enum<?>) c).name().equals(name)) return c;
        throw new IllegalStateException("Falta " + enumType.getName() + "." + name);
    }
}
