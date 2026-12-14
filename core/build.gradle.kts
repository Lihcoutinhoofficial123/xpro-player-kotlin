// Módulo :core — lógica PURA (sem Android): URLs Xtream, ativação, EPG/XMLTV,
// M3U, políticas de contas/cache/parental e o cruzamento esportivo.
// JVM puro pra rodar os testes unitários em qualquer máquina/CI sem emulador.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(libs.junit)
}
