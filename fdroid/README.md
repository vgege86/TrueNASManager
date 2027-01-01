# Publicar en F-Droid

`com.vgege.nasmanager.yml` es la ficha para F-Droid. La descripción, el icono y las capturas los toma de `fastlane/`.

## La primera vez

- [ ] Probar la app con un TrueNAS real.
- [ ] Configurar la firma (ver el README principal).
- [ ] Hacer público el repositorio: *Settings → General → Change visibility*.
- [ ] Pasar el código a la rama principal y, en *Actions → Release*, pulsar *Run workflow*: crea la etiqueta `v0.10.0` y
      publica el APK.
- [ ] Obtener la huella de la firma: sale en los avisos de esa ejecución, o con `apksigner verify --print-certs nas-manager-0.10.0.apk`
      (la línea *SHA-256 digest* del certificado).
- [ ] En la ficha, cambiar `commit: v0.10.0` por el identificador completo del commit y añadir lo de abajo.
- [ ] En GitLab, hacer un *fork* de <https://gitlab.com/fdroid/fdroiddata>, copiar la ficha en `metadata/` y abrir una
      *merge request*. Responder a lo que pida quien la revise.

## Con la misma firma que en GitHub

Dos compilaciones del mismo código salen idénticas. Así, F-Droid puede comprobar el APK de GitHub y repartir ese mismo,
con tu firma, y se puede pasar de uno a otro sin desinstalar. Para pedirlo, la ficha necesita:

```yaml
Builds:
  - versionName: 0.10.0
    # …
    binary: https://github.com/vgege86/TrueNASManager/releases/download/v%v/nas-manager-%v.apk

AllowedAPKSigningKeys: <la huella SHA-256, en minúsculas y sin dos puntos>
```

Sin eso, F-Droid la firma con una clave suya, y quien la tenga de GitHub tendrá que desinstalarla para cambiar.

## Después

F-Droid detecta solo las etiquetas nuevas, compila y publica. Suele tardar unos días.
