plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
}
/** Uses the finished app from the outside, the way a person does, so what gets tested is the shrunk release build. */
android {
    namespace = "gist.journey"
    compileSdk = 36
    defaultConfig { minSdk = 26; targetSdk = 36; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
    buildTypes { create("trial") { isDebuggable = true; signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
}
androidComponents { beforeVariants { it.enable = it.buildType == "trial" } }
dependencies {
    implementation("androidx.test:runner:1.7.0")
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
