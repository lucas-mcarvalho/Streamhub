import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Chave própria do app (keystore/), para que as novas versões instalem por cima das antigas.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.streamhub.anime"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.streamhub.anime"
        minSdk = 23
        targetSdk = 35
        // a mesma versão da release do GitHub (o app compara com ela ao procurar atualização)
        versionCode = 25
        versionName = (findProperty("appVersionName") as String?) ?: "0.18.0"
    }
    sourceSets["main"].assets.srcDirs("src/main/assets", "../mobile-assets")
    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            // só para testar a versão final no emulador (-PdebuggableRelease=true); a release publicada não usa
            isDebuggable = findProperty("debuggableRelease") == "true"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // o app web vem pronto em assets/www: não comprimir acelera a abertura
    androidResources { noCompress += listOf("js", "css", "html") }
    // a biblioteca do torrent é grande: comprimida no APK (o Android extrai ao instalar), o download cai pela metade
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // celulares x86 de 32 bits não existem mais (e o libtorrent nem tem essa versão)
            excludes += "lib/x86/**"
        }
    }
}

val media3 = "1.5.1"
val libtorrent = "2.1.0-39"
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    // a tela de abertura do sistema (Android 12+) e a mesma nos anteriores
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // torrent no próprio celular (libtorrent); as bibliotecas nativas de cada processador
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:$libtorrent")
    // áudio AC3/EAC3/DTS/TrueHD das fontes 4K, que muitos celulares não decodificam. FFmpeg da Jellyfin (GPL-3.0),
    // usado só quando o celular não tem o decodificador.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
}
