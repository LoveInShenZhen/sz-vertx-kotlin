plugins {
    kotlin("jvm")
    id("maven-publish")
}

val vertxVersion: String by rootProject.extra
val slf4jVersion: String by rootProject.extra

dependencies {
    implementation(project(":subProjects:sz-scaffold"))
    implementation("io.vertx:vertx-core:${vertxVersion}")
    implementation("io.vertx:vertx-web:${vertxVersion}")
    implementation("org.slf4j:slf4j-api:${slf4jVersion}")

    // 代码生成用
    implementation("com.squareup:kotlinpoet:1.15.2") {
        exclude(group = "org.jetbrains.kotlin")
    }

    testImplementation(kotlin("test"))
}

java {
    withSourcesJar()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}

kotlin {
    jvmToolchain(21)
}

tasks.test {
    useJUnitPlatform()
}