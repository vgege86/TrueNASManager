# Privacy

[Español](PRIVACY.md)

NAS Manager collects no data. It has no accounts, adverts, analytics or servers of its own.

- **Who it connects to:** only the NAS you add, at the address you type. The links you open (the web pages of your apps or
  the notes of a version) open in another app.
- **Two exceptions, only if you want them:** the icons of the apps and the screenshots of the catalog are not in the NAS. The
  app asks whether you want them, and only if you say yes, or if you ask for the screenshots of an app, does it download
  them from the address given by the catalog of each app, usually the TrueNAS website, which sees your IP address and which
  icons you ask for. They are kept in the cache of the app, and it can be turned off in the settings. The other one is the
  notification of new versions, which comes turned off: it asks GitHub once a day which is the latest, and GitHub sees your
  IP address.
- **What it keeps on the phone:** the address of your NAS and that of their network cards (to turn them on), your keys and
  passwords, encrypted with a key of the Android Keystore, your saved commands, what the widget last showed, how much each
  pool had used and what faults each disk had each day, for the forecasts and the notifications, and which disk tests are
  under way (not encrypted). It is left out of Android backups.
- **What leaves the phone:** what you do on your NAS, and the files you upload, export or share.
- **Opened files:** the last one you open stays in the cache of the app until you open another or Android clears it. The app
  you open it with can read it.
- **How to delete everything:** uninstall the app. The files you have saved or exported stay where you left them.

Your NAS keeps its own access log, and TrueNAS may connect to its own servers, for example to look for updates.
