import org.gradle.api.GradleException
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---------------------------------------------------------------------------
// 고정 디버그 서명키 (덮어쓰기 업데이트 시 입력정보 보존)
//
// 같은 패키지명(com.example.teslacam)이라도 서명키가 바뀌면 Android가 덮어쓰기 설치를 거부한다.
// 그러면 사용자가 기존 앱을 지우고 다시 설치해야 하고 SharedPreferences·filesDir·Android Keystore
// 비밀값이 전부 사라진다. 그래서 디버그 빌드도 아래 고정 키로 서명한다.
//
//  1) 환경변수 MYTESLA_KEYSTORE_PATH가 있으면 그 파일을 쓴다. (없는 파일이면 빌드를 중단한다 —
//     엉뚱하게 기본 키로 폴백해 서명이 갈라지는 것을 막기 위해서다.)
//  2) 없으면 워크스페이스의 고정 키 /workspace/tesla-camera-alert-signing/debug.keystore를 쓴다.
//  3) 둘 다 없는 외부 개발 환경(GitHub 클론 등)에서는 기본 Gradle 디버그 키로 폴백한다.
//
// 고정 키 파일(*.keystore)과 signing 폴더는 저장소·소스 zip에 절대 포함하지 않는다(.gitignore).
// 비밀번호 기본값은 Android 표준 디버그 키스토어 값(android / androiddebugkey / android)이다.
// 다른 키를 환경변수로 넘길 때는 MYTESLA_KEYSTORE_PASSWORD·MYTESLA_KEY_ALIAS·MYTESLA_KEY_PASSWORD를
// 함께 설정할 수 있다.
// ---------------------------------------------------------------------------
val fixedKeystoreEnvPath = (System.getenv("MYTESLA_KEYSTORE_PATH"))?.trim().orEmpty()
val defaultFixedKeystore = file("/workspace/tesla-camera-alert-signing/debug.keystore")
val fixedKeystoreFile: File? = when {
    fixedKeystoreEnvPath.isNotEmpty() -> {
        val envFile = file(fixedKeystoreEnvPath)
        if (!envFile.isFile) {
            throw GradleException(
                "MYTESLA_KEYSTORE_PATH 파일을 찾을 수 없습니다: $fixedKeystoreEnvPath\n" +
                    "고정 서명키 없이 빌드하면 업데이트 덮어쓰기가 불가능하므로 중단합니다."
            )
        }
        envFile
    }
    defaultFixedKeystore.isFile -> defaultFixedKeystore
    else -> null
}
val fixedKeystorePassword =
    System.getenv("MYTESLA_KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() } ?: "android"
val fixedKeyAlias =
    System.getenv("MYTESLA_KEY_ALIAS")?.takeIf { it.isNotEmpty() } ?: "androiddebugkey"
val fixedKeyPassword =
    System.getenv("MYTESLA_KEY_PASSWORD")?.takeIf { it.isNotEmpty() } ?: fixedKeystorePassword

android {
    namespace = "com.example.teslacam"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.teslacam"
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "1.2.3"
    }

    signingConfigs {
        if (fixedKeystoreFile != null) {
            create("myTeslaDebug") {
                storeFile = fixedKeystoreFile
                storeType = "PKCS12"
                storePassword = fixedKeystorePassword
                keyAlias = fixedKeyAlias
                keyPassword = fixedKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // 키 파일이 있는 환경에서는 고정 키로 서명, 없는 외부 환경은 AGP 기본 디버그 키로 폴백.
            if (fixedKeystoreFile != null) {
                signingConfig = signingConfigs.getByName("myTeslaDebug")
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.android.material:material:1.12.0")
    // v1.1.1: 홈 · 차량 상태 전체 화면 당겨서 새로고침
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // JVM 단위 테스트 전용(APK에는 포함되지 않음)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
