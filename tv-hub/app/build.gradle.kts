import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// StreamHub TV: filmes, séries e animes num app só, feito para a TV e o controle remoto. A interface é nativa
// (Compose for TV, em com.streamhub.hub); o player, o torrent e a atualização são os do app de anime (android-anime/),
// assim como a chave de assinatura.
val anime = rootProject.file("../android-anime")

val signing = Properties().apply {
    val f = File(anime, "keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    // o R das telas do player vem do app de anime (pacote com.streamhub.anime)
    namespace = "com.streamhub.anime"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.streamhub.hub"
        minSdk = 23
        targetSdk = 35
        // a mesma versão da release do GitHub (tag tv-vX.Y.Z; o app compara com ela ao procurar atualização)
        versionCode = 30
        versionName = (findProperty("appVersionName") as String?) ?: "1.24.0"
    }
    sourceSets["main"].apply {
        if (project.findProperty("publicApk") == "true") {
            assets.setSrcDirs(emptyList<File>())
        } else {
            assets.srcDirs("src/main/assets")
        }
        // imagens próprias de perfil, só no APK pessoal (scripts/build-tv-pessoal.sh); a release publicada não leva
        if (project.findProperty("personalAvatars") == "true") assets.srcDir(rootProject.file("pessoal"))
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
            // só para testar a versão final no emulador (-PdebuggableRelease=true); a release publicada não usa
            isDebuggable = findProperty("debuggableRelease") == "true"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), File(anime, "app/proguard-rules.pro"), "proguard-tv.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // APIs marcadas como experimentais no Compose for TV (rolagem com o foco fixo, cartões, chips)
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.tv.material3.ExperimentalTvMaterial3Api",
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
        )
    }
    buildFeatures { compose = true }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // TVs e TV boxes são ARM; o x86_64 fica para o emulador
            excludes += "lib/x86/**"
        }
    }
}

val media3 = "1.5.1"
val libtorrent = "2.1.0-39"
dependencies {
    testImplementation("junit:junit:4.13.2")
    // o org.json do Android não funciona nos testes da JVM
    testImplementation("org.json:json:20240303")
    implementation("androidx.core:core-ktx:1.15.0")
    // só para compilar a MainActivity e os temas do app de anime
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // só para compilar a tela do app de anime (MainActivity com WebView), que não entra neste app
    implementation("androidx.webkit:webkit:1.12.1")

    // interface: Compose for TV
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // imagens com cache em memória e em disco, no tamanho exato do cartaz
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    // instala os perfis de compilação do Compose mesmo fora da Play Store: a interface já abre fluida
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    // player (o mesmo do celular) e o FFmpeg para o áudio AC3/EAC3/DTS dos dublados
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:$libtorrent")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:$libtorrent")
}
