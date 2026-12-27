# SecondOS Health

The health and workout apps of SecondOS, a de-Googled operating system for smartwatches built from AOSP, in one package:

- **Health**: Steps, distance, active energy, hours on the move and heart rate, with daily goals
- **Workout**: Activities with GPS and heart rate, and strength training

The watch measures everything on its own, without a phone. When a phone is connected, the SecondOS app on it receives the measurements and saves them to Health Connect.

Written in Kotlin, with screens in Jetpack Compose (Compose for Wear OS). It is a system app of the SecondOS image (`secondos-vendor`, `apps/health`), signed with the platform key.

License: GPL-3.0 (`LICENSE`).
