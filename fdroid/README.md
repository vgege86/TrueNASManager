# Publicar en F-Droid

`com.vgege.nasmanager.yml` es la ficha para F-Droid. La descripción, el icono y las capturas los toma de `fastlane/`.

## La primera vez

- [x] Configurar la firma (ver el README principal) y publicar la 0.10.0 en GitHub.
- [x] Completar la ficha con el commit y la huella de la firma.
- [ ] Probar la app con un TrueNAS real.
- [x] Hacer público el repositorio (1 de enero de 2027).
- [ ] Esperar al 1 de julio de 2027. La [política de F-Droid](https://f-droid.org/docs/Inclusion_Policy) pide seis meses
      de desarrollo en público, salvo que la app ya tenga usuarios activos demostrables.
- [ ] Poner en la ficha la última versión: `versionName`, `versionCode`, `commit`, `CurrentVersion` y `CurrentVersionCode`.
- [ ] En GitLab, hacer un *fork* de <https://gitlab.com/fdroid/fdroiddata>, copiar la ficha en `metadata/` y abrir una
      *merge request*. Responder a lo que pida quien la revise.

## Con la misma firma que en GitHub

Dos compilaciones del mismo código salen idénticas. Así, F-Droid puede comprobar el APK de GitHub y repartir ese mismo,
con tu firma, y se puede pasar de uno a otro sin desinstalar. Lo piden `binary` y `AllowedAPKSigningKeys` en la ficha;
la huella sale en los avisos de cada publicación (*Actions → Release*).

## Después

F-Droid detecta solo las etiquetas nuevas, compila y publica. Suele tardar unos días.
