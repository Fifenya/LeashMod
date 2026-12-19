plugins {
    id 'java'
}

group = 'fifenya'

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

repositories {
    mavenCentral()
    maven { url = 'https://jitpack.io' }
}

def mindustryVersion = project.findProperty('mindustryVersion') ?: 'v160.8'

dependencies {
    compileOnly "com.github.Anuken.Mindustry:core:${mindustryVersion}"
    // Если сборка не видит arc.*, раскомментируй:
    // compileOnly "com.github.Anuken.Arc:arc-core:${mindustryVersion}"
}

// Jar с .class-файлами и mod.json — для ПК
jar {
    archiveFileName = 'LeashModDesktop.jar'
    from sourceSets.main.output
}

// Дексирование для Android: создаёт LeashModAndroid.jar с classes.dex
tasks.register('jarAndroid') {
    dependsOn 'jar'

    doLast {
        def sdkRoot = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        def sdk = sdkRoot ? new File(sdkRoot) : null

        if (sdk == null || !sdk.exists()) {
            throw new GradleException("Android SDK not found. Задайте ANDROID_HOME или собирайте через GitHub Actions.")
        }

        def platformRoot = new File(sdk, 'platforms').listFiles()
            ?.sort()
            ?.reverse()
            ?.find { new File(it, 'android.jar').exists() }

        if (platformRoot == null) {
            throw new GradleException("android.jar не найден в SDK platforms.")
        }

        def cp = configurations.compileClasspath.files + [new File(platformRoot, 'android.jar')]

        def command = ['d8']
        cp.each { command += ['--classpath', it.path] }
        command += ['--min-api', '21']
        command += ['--output', 'LeashModAndroid.jar']
        command += ['LeashModDesktop.jar']

        def process = new ProcessBuilder(command)
            .directory(file("$buildDir/libs"))
            .inheritIO()
            .start()

        def exitCode = process.waitFor()
        if (exitCode != 0) throw new GradleException("d8 failed with exit code $exitCode")
    }
}

// Итоговый jar для ВСЕХ платформ: .class + classes.dex + mod.json
tasks.register('deploy', Jar) {
    dependsOn 'jarAndroid', 'jar'
    archiveFileName = 'LeashMod.jar'

    from { zipTree("$buildDir/libs/LeashModDesktop.jar") }
    from { zipTree("$buildDir/libs/LeashModAndroid.jar") }

    doLast {
        file("$buildDir/libs/LeashModAndroid.jar").delete()
    }
}