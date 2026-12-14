plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

// Portões de qualidade (Refino 2): detekt + ktlint rodam no CI antes do APK.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    baseline = file("$rootDir/config/detekt/baseline.xml")
}

ktlint {
    android.set(true)
    outputToConsole.set(true)
    ignoreFailures.set(false)
}

android {
    namespace = "com.streamplayer.app"
    compileSdk = 36
    // Alinha com o SDK instalado (CI instala build-tools;36.0.0).
    buildToolsVersion = "36.0.0"

    defaultConfig {
        // Continuidade com o app atual (Cordova): o pacote Android NÃO muda.
        applicationId = "com.streamplayer.app"
        // minSdk 24 (Android 7.0): cobre TV Box e aparelhos antigos dos clientes
        // (princípio do Willian: o app se adequa a TODOS os aparelhos).
        // java.time em API 24/25 via core library desugaring.
        minSdk = 24
        targetSdk = 36
        versionCode = 13
        versionName = "1.1.11-kotlin"
        // Chave TMDB fora do código (repo público): vem do segredo
        // TMDB_API_KEY do CI ou da variável de ambiente local. Sem ela,
        // os fundos/notas do TMDB só ficam vazios — o app não quebra.
        val tmdbApiKey = System.getenv("TMDB_API_KEY") ?: (findProperty("tmdbApiKey") as String?) ?: ""
        buildConfigField("String", "TMDB_API_KEY", "\"" + tmdbApiKey + "\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
        }
        // BUILD DE TESTE PRO APARELHO (v2.9): o Willian testava o APK DEBUG
        // (sem minify, debuggable — Compose/listas bem mais lentos, parte das
        // lagadas ao rolar). "aparelho" é release-like (nome não pode começar com test): minify + shrink +
        // debuggable=false + profileable (src/aparelho/AndroidManifest.xml),
        // MAS com a assinatura DEBUG, pra instalar por cima do que já está
        // no aparelho sem desinstalar. É este APK que o CI entrega pra ele;
        // debug continua existindo pros portões (drawgate/AVD/Test Lab).
        create("aparelho") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release", "debug")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Jeito novo (Kotlin 2.3): compilerOptions no lugar do kotlinOptions.
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Harness de dados fictícios compartilhado entre o portão JVM
    // (src/test, Robolectric) e o soak em AVD (src/androidTest).
    sourceSets {
        getByName("test") { java.srcDir("src/sharedDrawGate/java") }
        getByName("androidTest") { java.srcDir("src/sharedDrawGate/java") }
    }

    // Portão de desenho (2026-12-10): testes JVM com Robolectric desenham
    // TODAS as telas principais (captureToImage) antes do APK sair — foi um
    // crash de desenho na Home que a v2.3 levou ao aparelho. Recursos
    // Android entram no classpath do teste; heap/fork únicos e conservadores.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "512m"
                it.maxParallelForks = 1
                // Robolectric baixa o android-all em runtime do Maven Central;
                // a JVM de teste não herda o proxy do daemon — repassa.
                // O download do android-all do Robolectric usa o tmpdir;
                // dentro do build ele nunca estoura um /tmp pequeno (VM/CI).
                val testTmp =
                    layout.buildDirectory
                        .dir("test-tmp")
                        .get()
                        .asFile
                        .apply { mkdirs() }
                it.systemProperty("java.io.tmpdir", testTmp.absolutePath)
                // captureRoboImage grava o PNG do desenho (sem golden:
                // o portão reprova crash/tela vazia, não diff de pixel).
                it.systemProperty("roborazzi.test.record", "true")
                it.systemProperty("robolectric.dependency.repo.id", "central")
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2",
                )
                listOf(
                    "http.proxyHost",
                    "http.proxyPort",
                    "http.proxyUser",
                    "http.proxyPassword",
                    "http.nonProxyHosts",
                    "https.proxyHost",
                    "https.proxyPort",
                    "https.proxyUser",
                    "https.proxyPassword",
                    "https.nonProxyHosts",
                ).forEach { key ->
                    System.getProperty(key)?.let { value -> it.systemProperty(key, value) }
                }
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Lógica pura compartilhada e testada (:core — URLs, ativação, EPG, esportes)
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Player: Media3/ExoPlayer + decoder FFmpeg (mkv/avi e codecs extras, como no app atual)
    // Formatos confirmados pelo Willian (Refino 3): HLS + MPEG-DASH + SmoothStreaming.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.exoplayer.smoothstreaming)
    implementation(libs.androidx.media3.ui)
    // media3-session saiu na v2.2 junto com o PlaybackService órfão (segundo
    // ExoPlayer que nunca tocava); volta quando o serviço for ligado de verdade.
    implementation(libs.jellyfin.media3.ffmpeg)

    // Chromecast de verdade (v2.3, ordem do Willian): framework oficial do
    // Cast + mediarouter, receiver padrão (sem registro/conta). O botão
    // Transmitir abre a escolha da TV e a barra de controle do Cast.
    implementation(libs.play.services.cast.framework)
    implementation(libs.androidx.mediarouter)

    // O cast-framework 23 puxa mediarouter 1.9.0-beta01, que exige
    // compileSdk 37/AGP 9.1 (CI provou); força a 1.8.1, última compatível
    // com compileSdk 36. Sai quando a pilha subir pra AGP 9.
    configurations.configureEach {
        resolutionStrategy {
            force("androidx.mediarouter:mediarouter:1.8.1")
        }
    }

    // Banco local e configurações
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    // Rede
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // Capas com cache — Coil é a peça das capas rápidas (prioridade do Willian, Refino 3):
    // cache de memória + disco e tamanhos certos por uso (ver XProApp.newImageLoader).
    implementation(libs.coil.compose)

    // Palette (cores das capas no visual) + Lottie (animações premium) + Baseline Profiles
    implementation(libs.androidx.palette.ktx)
    implementation(libs.lottie.compose)
    implementation(libs.androidx.profileinstaller)

    // Downloads/atualizações em segundo plano
    implementation(libs.androidx.work.runtime.ktx)

    // QR Code da ativação gerado no aparelho (offline)
    implementation(libs.zxing.core)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    // Portão de desenho: Robolectric + Compose UI Test na JVM (ver drawgate/).
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    // Declara a ComponentActivity que o createComposeRule() precisa.
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    // Soak em AVD (CI): mesmo harness, aparelho emulado de verdade.
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
