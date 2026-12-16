# Third-party components

Phone Agent does not redistribute or impersonate the Shizuku application.
Its fixed local shell handoff and encrypted ADB key storage are adapted from
the design of RikkaApps/Shizuku (Apache License 2.0):
- https://github.com/RikkaApps/Shizuku/blob/master/manager/src/main/java/moe/shizuku/manager/adb/AdbKey.kt
- https://github.com/RikkaApps/Shizuku/blob/master/starter/src/main/java/moe/shizuku/starter/ServiceStarter.java
- https://github.com/RikkaApps/Shizuku-API/blob/master/server-shared/src/main/java/rikka/shizuku/server/UserService.java

The implementation is intentionally restricted to a local ADB connection and
Phone Agent's own existing SIM-call Binder, not a generic privileged API.

- LibADB Android 3.1.1, Muntashir Al-Islam (Apache-2.0 OR GPL-3.0-or-later);
  choose Apache-2.0 for this integration. It includes an LGPL dependency;
  consult https://github.com/MuntashirAkon/libadb-android/tree/3.1.1/LICENSES
  and https://github.com/MuntashirAkon/spake2-java for the corresponding source,
  license and notices. The library is unmodified and separately resolved by
  Gradle. For distribution beyond a personal test, review and fulfill the
  LGPL redistribution/relinking obligations.
- Conscrypt Android 2.5.3 (Apache-2.0): https://github.com/google/conscrypt
- Bouncy Castle 1.81 (MIT-style): https://www.bouncycastle.org/licence.html
