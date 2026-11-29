plugins { kotlin("jvm") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
sourceSets.main { resources.srcDir(rootProject.file("contract")) }
dependencies {
    implementation(project(":workout-core"))
    // Android supplies org.json; the JVM tests use the same API with a real implementation.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test-junit"))
}

kotlin { sourceSets.getByName("test").kotlin.srcDir(rootProject.file("test-support")) }
