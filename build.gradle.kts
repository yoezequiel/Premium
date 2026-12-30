plugins { java }

group = "dev.premium"
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
}

val minimumApi = providers.gradleProperty("minimumApi").get()
val latestApi = providers.gradleProperty("latestApi").get()

dependencies {
    compileOnly("io.papermc.paper:paper-api:$minimumApi")
    compileOnly("com.github.retrooper:packetevents-spigot:2.15.1")
    compileOnly("io.netty:netty-transport:4.1.115.Final")
}

tasks.compileJava { options.release.set(21); options.encoding = "UTF-8" }

tasks.processResources {
    filteringCharset = "UTF-8"
    inputs.property("version", project.version)
    filesMatching("plugin.yml") { expand("version" to project.version) }
}

// Compila el mismo código contra la última API para detectar roturas pronto.
val latestClasspath: Configuration by configurations.creating {
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 25)
    }
}
dependencies {
    latestClasspath("io.papermc.paper:paper-api:$latestApi")
    latestClasspath("com.github.retrooper:packetevents-spigot:2.15.1")
    latestClasspath("io.netty:netty-transport:4.1.115.Final")
}

val compileLatest by tasks.registering(JavaCompile::class) {
    source = sourceSets.main.get().java
    classpath = latestClasspath
    destinationDirectory.set(layout.buildDirectory.dir("latest-check"))
    options.release.set(25)
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:removal")
}
tasks.check { dependsOn(compileLatest) }
tasks.build { dependsOn(compileLatest) }
