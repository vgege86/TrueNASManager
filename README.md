# NAS Manager

[English](README.en.md)

App Android para gestionar TrueNAS desde el móvil, con consola SSH. Habla directamente con el NAS por su
API JSON-RPC sobre WebSocket: no hay servidor intermedio ni cuenta.

Necesita **TrueNAS 25.04 o posterior** y **Android 8 o posterior**. No está afiliada a TrueNAS ni a iXsystems.

<p>
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/1.png" width="23%" alt="Panel">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/2.png" width="23%" alt="Apps">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/4.png" width="23%" alt="Pools">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/11.png" width="23%" alt="Discos y su prueba periódica">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/8.png" width="23%" alt="Salud de un disco">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/6.png" width="23%" alt="Archivos">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/3.png" width="23%" alt="Consola">
<img src="fastlane/metadata/android/es-ES/images/phoneScreenshots/12.png" width="23%" alt="Red y Wake-on-LAN">
</p>

## Qué hace

- En español y en inglés. Usa el idioma del móvil, o el que elijas en los ajustes de la app.
- Varios NAS, con modo de solo lectura por cada uno.
- Panel en directo: CPU, temperatura, memoria, red y discos. Con detalle o compacto, y con las tarjetas que elijas.
- Pools (estado, espacio, topología, errores, verificación) y discos (temperatura, modelo, número de serie).
- Previsión de cuándo se llenará cada pool, y salud de cada disco: horas, sectores dañados, desgaste y temperaturas.
- Crear pools y ampliarlos.
- Batería del SAI (UPS) y cuánto aguantaría, si lo tienes.
- Todos tus NAS en una sola pantalla.
- Desbloquear y bloquear datasets cifrados.
- Cambiar un disco averiado: retirarlo del pool, sustituirlo por otro o volver a activarlo.
- Apps: abrir, iniciar, detener, reiniciar, actualizar, volver a desplegar y ver sus registros. Instalar desde el
  catálogo de TrueNAS, viendo antes su descripción, sus capturas y los permisos que pide, o con un fichero Docker Compose, cambiar su configuración y borrarlas. Actualizar todas a la vez, o
  las que elijas, y volver a una versión anterior. Buscar entre las instaladas, ver lo que gasta cada una (CPU, memoria,
  disco y red) y ordenarlas por ello. Borrar las imágenes de Docker que ya no se usan.
- Máquinas virtuales y contenedores Linux: crear, cambiar y borrar; añadir y quitar discos, CD, red, pantalla y carpetas
  del NAS; iniciar, apagar, reiniciar, pausar y forzar el apagado. La pantalla de una máquina se abre en el navegador.
- Datasets: por niveles, como carpetas, o en árbol, según prefieras. Ver sus archivos, crear, poner cuota y compresión, y
  borrar, mostrando antes qué se perdería.
- Gráficas de la última hora, día, semana o mes: CPU, memoria, red, discos y temperaturas.
- Actualizar TrueNAS, guardando antes en el móvil su configuración, que también se puede guardar en cualquier momento.
- Archivos: abrir, descargar, subir, copiar, mover, crear carpetas, renombrar, ordenar y borrar, uno o varios, por SSH. Y buscar por
  su nombre en una carpeta y en todas las de dentro.
  También se pueden subir desde otra app del móvil con *Compartir*.
- Editor de ficheros de texto (YAML, configuración, XML, JSON…), que avisa si algo los ha cambiado mientras tanto.
- Encender el NAS por la red (Wake-on-LAN), también con un botón en los ajustes rápidos del móvil, y ver si la
  tarjeta de red lo tiene activado, o activarlo.
- Pedir a un disco que se compruebe a fondo (prueba SMART corta o larga), con aviso al terminar, o programarlo para todos
  cada semana o cada mes.
- Quién está usando las carpetas compartidas por SMB, también antes de apagar o reiniciar.
- Avisos en el móvil de las alertas nuevas, de las apps que se paran por un error, de los discos demasiado calientes o que
  van a peor, de los pools que se llenan, de las copias que no se hacen y de si el NAS deja de responder. Con horas de silencio y,
  si quieres, un resumen cada lunes.
- Snapshots: crear, restaurar, borrar, copiar a un dataset nuevo, y ver sus archivos y recuperarlos uno a uno.
- Qué ocupa el espacio: cuánto cada carpeta y cada snapshot.
- Carpetas compartidas (SMB y NFS): crear, activar y dejar de compartir. Puede crear el dataset con los permisos
  adecuados.
- Usuarios y grupos: crear, cambiar contraseñas, bloquear y eliminar.
- Copias: ver, ejecutar, pausar y eliminar snapshots automáticos, replicación, nube, TrueCloud y rsync. Programar
  snapshots; las demás se crean en la web de TrueNAS, porque piden credenciales del otro lado.
- Red: interfaces, nombre, puerta de enlace y DNS. Las direcciones IP solo se ven, para no perder el acceso al NAS.
- Servicios (SMB, NFS, SSH…): iniciar, detener, reiniciar y arranque automático.
- Tareas programadas (cron) y comandos al arrancar y al apagar el NAS: crear, cambiar, pausar, ejecutar y borrar.
- Permisos de carpetas: propietarios, y qué puede hacer cada usuario y grupo, también en todo lo que hay dentro.
- Tareas en curso y recientes del NAS, y alertas.
- Reiniciar y apagar, con confirmación.
- Consola SSH: varias sesiones que siguen abiertas en segundo plano, teclas especiales, comandos guardados,
  acceso con contraseña o con clave creada en el móvil.
- Shell de TrueNAS, y consola de cada app, máquina o contenedor, sin activar el servicio SSH.
- Modo avanzado: todo lo demás que ofrece la API de tu TrueNAS, con formularios hechos a partir de su propia
  descripción, en inglés. Solo queda fuera lo que necesita enviar o recibir ficheros.
- Exportar los NAS guardados a un fichero cifrado con contraseña, e importarlo en otro móvil.
- En tabletas y con el móvil tumbado, las tarjetas van en columnas. Tirando hacia abajo se actualiza lo que se ve.
- Ajustes: idioma, tema, colores de la app o del fondo de pantalla, iconos de las apps, grados Celsius o Fahrenheit, tamaño del texto de la consola, bloqueo con huella y ocultar el
  contenido en las apps recientes.
- Widgets para la pantalla de inicio, al día cada 15 minutos: uno con el estado, el espacio y las alertas, y otro con las
  apps en marcha y por actualizar. Al mantener pulsado el icono, accesos a la consola, los archivos y las apps.

## Instalar

1. Desde el móvil, entra en la [última versión](https://github.com/vgege86/TrueNASManager/releases/latest) y descarga el
   fichero `.apk`.
2. Ábrelo y, si Android lo pide, permite instalar apps desde ahí.

Para actualizar, instala la nueva encima: los NAS guardados se conservan.

## Conectar con tu NAS

- **Clave API:** en la web de TrueNAS, menú de tu usuario → *My API Keys* → *Add*. La app usa siempre `https`:
  TrueNAS revoca las claves API que se usan sin cifrar.
- **Certificado:** TrueNAS crea uno propio. La primera vez la app muestra su huella y, cuando la aceptas, exige
  siempre ese mismo.
- **SSH:** activa el servicio en *System → Services*. Si usas clave, copia la clave pública de la app en
  *Credentials → Users → tu usuario → Authorized Keys*.
- **Shell de TrueNAS y de las apps:** usa la clave API. El usuario necesita un privilegio con *Web Shell* activado
  (*Credentials → Groups → Privileges*); el administrador ya lo tiene. La consola de una máquina virtual muestra su
  puerto serie, así que el sistema invitado tiene que usarlo.
- **Copiar y mover archivos:** lo hace el propio NAS, sin pasar por el móvil, y termina lo empezado aunque se pierda la
  conexión. Mover dentro de un dataset es inmediato; a otro, se copia y luego se borra el original. La shell del usuario
  SSH tiene que permitir comandos (bash, por ejemplo). Lo copiado toma los permisos de la carpeta de destino.
- **Archivos:** usan el mismo acceso SSH que la consola, con los permisos de ese usuario. Lo que se copia sigue aunque
  salgas de la app. Al descargar varios, o una carpeta, se elige una carpeta del móvil; Android no deja elegir la propia
  *Descargas*, pero sí una dentro de ella. Los enlaces no se descargan. Los datasets no se pueden borrar ni renombrar desde ahí, tampoco las carpetas que los contienen.
- **Editor de texto:** hasta 256 KB y solo UTF-8, para no estropear otros. Al guardar conserva el propietario, los
  permisos y los finales de línea.
- **Cambiar un disco:** en Discos, el menú ⋮ de cada disco del pool. Comprueba el número de serie antes de sacar nada.
- **Crear y ampliar pools:** solo ofrece los discos que nadie usa, y pide confirmarlo antes de borrarlos. No cifra el
  pool, ni añade caché, registro o discos de reserva, ni destruye pools: eso se hace desde la web de TrueNAS.
- **Salud de los discos:** TrueNAS ya no da los datos SMART a las apps, así que se leen por SSH con `smartctl`. Si tu
  usuario SSH no es `root`, tiene que poder usar sudo: con su contraseña, o añadiendo `/usr/sbin/smartctl` a *Allowed
  sudo commands with no password* si entras con clave.
- **Previsión de espacio:** TrueNAS no guarda cuánto ocupaban los pools, así que la app lo apunta una vez al día, cuando
  la abres o cuando mira el NAS para los avisos o el widget. Hace falta una semana para la primera previsión.
- **Historial de los discos:** la app apunta los sectores dañados y los errores del cable cada vez que abres la ficha de un
  disco. En Más → Alertas puedes pedir que lo mire cada día por SSH; los discos dormidos no los despierta.
- **Comprobar un disco:** con el mismo acceso SSH. La prueba la hace el propio disco, sigue aunque cierres la app y no toca
  tus datos. La periódica es una tarea programada del NAS, que funciona sin el móvil.
- **Versiones nuevas:** si lo activas en los ajustes, la app pregunta a GitHub una vez al día si hay una. Nunca instala nada sola.
- **Buscar en las carpetas:** usa `find` por SSH, así que solo encuentra lo que tu usuario puede ver. No mira dentro de
  los snapshots, salvo que abras uno.
- **Quién está conectado:** hace falta una clave API que pueda administrar las carpetas compartidas.
- **Resumen semanal:** se activa en los ajustes de la app y cuenta los NAS que tienen los avisos activados.
- **Recuperar de un snapshot:** usa el acceso SSH. Lo devuelve a la carpeta de donde era sin pisar lo que haya ahora.
- **Encender el NAS:** el botón sale cuando no responde, si la app ya se ha conectado antes. Hace falta tener activado
  Wake-on-LAN en la BIOS y en la tarjeta de red del NAS, y estar en su misma red. Lo segundo se ve y se activa en
  Más → Red, por SSH: si tu usuario no es `root` y entra con clave, añade `/usr/sbin/ethtool` a *Allowed sudo commands with
  no password*. Al activarlo se crea una tarea de arranque, para que siga así cuando el NAS se reinicie.
- **Avisos:** se activan en Más → Alertas, para cada NAS. La app mira el NAS cada 15 minutos más o menos (Android lo
  espacia con el móvil en reposo), sin ningún servidor intermedio. También avisa, si quieres, de las apps que se pueden actualizar. De que no responde solo avisa si el móvil está en la
  misma red desde la que lo consultó por última vez, porque fuera de casa lo normal es no llegar a él.
- **Fuera de casa:** usa una VPN (Tailscale, WireGuard). No abras el NAS a internet. En los datos del NAS puedes poner
  una segunda dirección, la de la VPN: la app prueba primero la de casa y usa la que responda. El puerto SSH es el mismo en las dos.

## Seguridad

Las claves y contraseñas se guardan cifradas con una clave del Android Keystore y quedan fuera de las copias de
seguridad. El bloqueo con huella protege la entrada a la app; no añade otra capa de cifrado, y no oculta el widget ni
los avisos.

El fichero de *Exportar los NAS* contiene las claves, cifradas con AES-256 y una clave derivada de tu contraseña
(PBKDF2). Quien tenga las dos cosas puede entrar en tus NAS, y sin la contraseña no se puede recuperar nada.

El modo de solo lectura vale también para el modo avanzado: solo deja pasar las consultas que se sabe que no cambian
nada.

## Desarrollo

| Módulo | Contenido |
|---|---|
| `core` | Cliente de la API, modelos y SSH. Kotlin puro, sin Android |
| `mock-nas` | NAS simulado, para las pruebas y para usar la app sin tocar el real |
| `app` | La aplicación (Jetpack Compose) |

```sh
./gradlew :core:test :app:testDebugUnitTest   # pruebas; deja capturas en app/build/screenshots
./gradlew :app:assembleDebug
./gradlew :mock-nas:run                       # NAS simulado en el puerto 8443 (--args="8443 V26" para otra versión)
```

Con `FORMS_DIR` apuntando a una carpeta con esquemas de métodos y de apps, `SweepTest` rellena todos sus formularios
(el formato está descrito en la propia prueba).

Desde el emulador, el NAS simulado está en `10.0.2.2:8443`, con usuario `demo` y clave API `1-demo`.

### Traducir

Los textos están en `app/src/main/res/values/strings.xml` (inglés) y `values-es/strings.xml`. Para añadir un idioma, copia
el primero en `values-<código>/`, tradúcelo y añade el código a `res/xml/languages.xml` y a `LANGUAGES`, en `Texts.kt`. Una
prueba comprueba que no falte ningún texto.

### Firmar tus compilaciones

Android solo actualiza una app si las dos versiones llevan la misma firma. Sin configurar nada, cada compilación
de GitHub usa una distinta y habría que desinstalar antes de actualizar, perdiendo los datos guardados. Para evitarlo:

```sh
keytool -genkeypair -v -keystore release.jks -alias nasmanager -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.jks
```

Sin un ordenador con Java vale `openssl`, que TrueNAS ya trae. En una consola del NAS, dentro de una carpeta que solo
puedas leer tú, hace lo mismo y deja en `firma.txt` el texto para GitHub:

```sh
umask 077
openssl req -x509 -newkey rsa:4096 -days 10000 -nodes -subj "/CN=NAS Manager" -keyout - -out - 2>/dev/null | openssl pkcs12 -export -name nasmanager -out release.jks
base64 -w0 release.jks > firma.txt
```

Usa la misma contraseña para el almacén y la clave. En GitHub, *Settings → Secrets and variables → Actions*, crea
`KEYSTORE_BASE64` con la salida de `base64` y `KEYSTORE_PASSWORD` con la contraseña. Guarda `release.jks` en
un lugar seguro y no lo subas al repositorio.

### Publicar una versión

1. En `app/build.gradle.kts`, sube `versionName` y `versionCode` (1.0.0 es 10000).
2. Escribe las novedades en `fastlane/metadata/android/*/changelogs/<versionCode>.txt`.
3. En GitHub, *Actions → Release → Run workflow*, con la rama `main`. Crea la etiqueta y publica el APK firmado; hace falta haber
   configurado la firma.

Cómo llevarla a F-Droid está en [fdroid/README.md](fdroid/README.md).

## Privacidad y licencia

La app no recoge ningún dato: ver [PRIVACY.md](PRIVACY.md).

Copyright © 2026 vgege86. Software libre con licencia [GPL-3.0](LICENSE), sin ninguna garantía. Las librerías que
incluye y sus licencias están en [THIRD_PARTY.md](THIRD_PARTY.md). La consola usa
[termlib](https://github.com/connectbot/termlib) y `sshlib`, de ConnectBot.
