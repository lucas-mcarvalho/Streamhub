import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// O StreamHub Filmes é o mesmo app nativo do StreamHub Anime (player, torrent, atualização), com outro app web
// (filmes-app/), outro nome, outro ícone e outro id: os dois ficam instalados lado a lado.
val anime = rootProject.file("../android-anime")

// a mesma chave de assinatura do app de anime (android-anime/keystore/)
val signing = Properties().apply {
    val f = File(anime, "keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    // as classes vêm do app de anime (pacote com.streamhub.anime)
    namespace = "com.streamhub.anime"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.streamhub.filmes"
        minSdk = 23
        targetSdk = 35
        // a mesma versão da release do GitHub (tag filmes-vX.Y.Z; o app compara com ela ao procurar atualização)
        versionCode = 16
        versionName = (findProperty("appVersionName") as String?) ?: "1.10.0"
    }
    sourceSets["main"].apply {
        assets.srcDirs("src/main/assets", File(anime, "mobile-assets"))
        java.srcDir(File(anime, "app/src/main/java"))
        res.srcDirs(File(anime, "app/src/main/res"), "src/main/res")
    }
    signingConfigs {
        if (signing.isNotEmpty()) {
            create("release") {
                storeFile = File(anime, signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            isDebuggable = findProperty("debuggableRelease") == "true"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), File(anime, "app/proguard-rules.pro"), "proguard-filmes.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("js", "css", "html") }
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
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:$libtorrent")
    // áudio dos filmes dublados e dos Blu-ray: AC3/EAC3 ("DUAL 5.1"), DTS e TrueHD, que muitos celulares não
    // decodificam. FFmpeg da Jellyfin (GPL-3.0), usado só quando o celular não tem o decodificador.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
}
