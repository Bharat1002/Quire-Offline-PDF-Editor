# Quire — Build Environment Record

> Recorded during Wave 0 verification on **20 December 2026**.

| Tool / Component | Verified Version / Value |
| :--- | :--- |
| **OS** | Windows (PowerShell 5.1) |
| **JDK** | Oracle JDK `21.0.7` (Java 17 bytecode target) |
| **Gradle Wrapper** | `8.13` (`gradle-8.13-bin`) |
| **Android Gradle Plugin (AGP)** | `8.9.2` (meets Android 16 / API 36 `8.9.0+` floor) |
| **Kotlin / KSP** | `2.1.20` / `2.1.20-1.0.32` (KSP only; zero KAPT) |
| **Compose BOM** | `2025.09.00` |
| **Android SDK** | `minSdk = 35`, `compileSdk = 36`, `targetSdk = 36`, `build-tools;36.0.0` |
| **DI & Background Stack** | Manual Constructor Injection (`QuireAppContainer`), zero Hilt, zero WorkManager, zero Coil |

## Canonical Gradle Verification Commands (PowerShell)

```powershell
# Wave 0
.\gradlew.bat :core:model:test :app:assembleDebug :app:assembleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies :app:verifyNoRemoteLoadingCode :app:verify16KbSupport

# Wave 1
.\gradlew.bat :core:common:testDebugUnitTest :core:database:testDebugUnitTest :core:pdf-engine:testDebugUnitTest :core:ui:testDebugUnitTest :app:assembleDebug

# Wave 2 (MVP)
.\gradlew.bat :feature:home:testDebugUnitTest :feature:viewer:testDebugUnitTest :feature:tools:testDebugUnitTest :app:assembleDebug

# Full Suite + Release Audit
.\gradlew.bat testDebugUnitTest :app:assembleRelease :app:verifyNoInternetPermission :app:verifyForbiddenSdkDependencies :app:verifyNoRemoteLoadingCode :app:verify16KbSupport
```
