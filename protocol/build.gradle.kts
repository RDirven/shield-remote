plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.protobuf)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

protobuf {
    protoc { artifact = libs.protobuf.protoc.get().toString() }
    generateProtoTasks {
        all().configureEach {
            builtins { named("java") { option("lite") } }
        }
    }
}

dependencies {
    api(libs.protobuf.javalite)
    api(libs.coroutines.core)
    implementation(libs.bouncycastle.pkix)
    testImplementation(libs.junit)
}

// Nagebouwde Shield voor tests met een emulator:
//   gradlew :protocol:runFakeShield
tasks.register<JavaExec>("runFakeShield") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("nl.shieldremote.protocol.FakeShieldKt")
    standardInput = System.`in`
}

// De verbindingstests wachten vooral op echte time-outs; naast elkaar scheelt dat veel tijd.
tasks.test {
    maxParallelForks = 4
}
