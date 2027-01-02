# Privacidad

[English](PRIVACY.en.md)

NAS Manager no recoge ningún dato. No tiene cuentas, publicidad, analíticas ni servidores propios.

- **Con quién se conecta:** solo con los NAS que añades, en la dirección que escribes. Los enlaces que abres (las webs de
  tus apps o las notas de una versión) se abren en otra app.
- **Dos excepciones, solo si tú quieres:** los iconos de las apps y las capturas del catálogo no están en el NAS. La
  app pregunta si los quieres, y solo si dices que sí, o si pides las capturas de una app, los descarga de la dirección que da el catálogo de cada app, normalmente la web de TrueNAS, que ve tu
  dirección IP y qué iconos pides. Se guardan en la memoria temporal de la app, y se puede quitar en los ajustes.
  La otra es el aviso de versiones nuevas, que viene apagado: pregunta a GitHub una vez al día cuál es la última, y GitHub ve
  tu dirección IP.
- **Qué guarda en el móvil:** la dirección de tus NAS y la de sus tarjetas de red (para encenderlos), tus claves y contraseñas, cifradas con una clave del Android
  Keystore, tus comandos guardados, lo último que mostró el widget y cuánto ocupaba cada pool y qué fallos tenía cada disco cada día, para las previsiones y los avisos, y qué pruebas de disco están en marcha (sin cifrar). Queda fuera de las copias de seguridad de Android.
- **Qué sale del móvil:** lo que haces en tu NAS, y los ficheros que tú subes, exportas o compartes.
- **Archivos abiertos:** el último que abres se queda en la memoria temporal de la app hasta que abres otro o Android la
  limpia. La app con la que lo abres puede leerlo.
- **Cómo borrarlo todo:** desinstala la app. Los ficheros que hayas guardado o exportado siguen donde los dejaste.

Tu NAS guarda su propio registro de accesos, y TrueNAS puede conectarse por su cuenta a sus servidores, por ejemplo para
buscar actualizaciones.
