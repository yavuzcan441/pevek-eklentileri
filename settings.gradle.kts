rootProject.name = "PevekEklentileri"

// tools/generate.mjs her site ve paket için generated/<Modul> klasörü üretir.
File(rootDir, "generated").listFiles()
    ?.filter { it.isDirectory && File(it, "build.gradle.kts").exists() }
    ?.sortedBy { it.name }
    ?.forEach { dir ->
        include(dir.name)
        project(":${dir.name}").projectDir = dir
    }
