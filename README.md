# Premium

Login automático para cuentas originales de Minecraft en servidores **offline** (Paper 26.4+).

Quien tiene Minecraft original escribe `/premium` una vez. Desde entonces el servidor verifica su cuenta con Mojang en cada entrada:

- entra sin `/login` (se integra con SimpleLogin);
- nadie puede usar ese nombre desde una cuenta no original: el servidor lo rechaza;
- conserva su **UUID offline**, así que no pierde inventario, casas ni datos;
- ve su skin.

Los demás jugadores no notan nada: siguen entrando con contraseña.

## Cómo funciona

Minecraft 26.4 cambió el intercambio de claves del login, y los plugins que lo reimplementaban (FastLogin con ProtocolLib) dejaron de funcionar. Premium no reimplementa la criptografía: con PacketEvents intercepta el saludo de login de las cuentas premium y activa, solo para esa conexión, la misma rama que usa el servidor en modo online. El cifrado y la consulta a Mojang los hace el propio servidor.

## Activación

1. El jugador, ya logueado, usa `/premium` y confirma con `/premium confirmar`.
2. El plugin comprueba con Mojang que exista una cuenta original con ese nombre y lo desconecta.
3. Al volver a entrar con su Minecraft original queda verificado.

Si no tenía cuenta original, el servidor lo rechaza **una vez** y el login premium se desactiva solo.

Si un nombre verificado pasa a otra cuenta de Mojang, se bloquea el acceso hasta que un administrador lo revise.

## Comandos

| Comando | Qué hace |
|---|---|
| `/premium` | Explica y pide confirmación |
| `/premium confirmar` | Activa el login premium |
| `/premium desactivar` | Vuelve al login con contraseña |
| `/premium estado` | Muestra si está activo |
| `/premium admin lista` | Cuentas premium (`premium.admin`) |
| `/premium admin quitar <jugador>` | Quita el login premium de alguien |
| `/premium admin recargar` | Recarga los mensajes |

## Requisitos

- Paper 26.4 o superior en `online-mode=false`.
- [PacketEvents](https://modrinth.com/plugin/packetevents) 2.15+.
- SimpleLogin (opcional, para el inicio de sesión automático).

Los jugadores de Bedrock (Geyser/Floodgate) no pueden usarlo.

## Compilar

```
./gradlew build
```

El jar queda en `build/libs/`.
