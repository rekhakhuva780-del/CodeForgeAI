package com.codeforge.ai.data.repository

import android.content.Context
import android.net.Uri
import com.codeforge.ai.data.local.ProjectDao
import com.codeforge.ai.data.local.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import android.provider.OpenableColumns

data class ProjectFileItem(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

class ProjectRepository(
    private val context: Context,
    private val projectDao: ProjectDao
) {
    private val projectsRoot: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    private val exportsRoot: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    private val backupsRoot: File
        get() = File(context.filesDir, "backups").apply { mkdirs() }

    fun observeProjects(): Flow<List<ProjectEntity>> = projectDao.observeAll()

    suspend fun getProject(id: Long): ProjectEntity? = projectDao.getById(id)

    suspend fun createProject(name: String, type: String): ProjectEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim().replace(Regex("[^a-zA-Z0-9_\\- ]"), "").ifBlank { "UntitledProject" }
        val folderName = "${cleanName.replace(" ", "_")}_${System.currentTimeMillis()}"
        val dir = File(projectsRoot, folderName).apply { mkdirs() }

        when (type.uppercase()) {
            "ANDROID" -> scaffoldAndroidProject(dir, cleanName)
            "WEB" -> scaffoldWebProject(dir, cleanName)
            "PYTHON" -> scaffoldPythonProject(dir, cleanName)
            else -> scaffoldAndroidProject(dir, cleanName)
        }

        val entity = ProjectEntity(
            name = cleanName,
            type = type.uppercase(),
            localPath = dir.absolutePath
        )
        val id = projectDao.insert(entity)
        entity.copy(id = id)
    }

    suspend fun renameProject(project: ProjectEntity, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim().ifBlank { return@withContext }
        projectDao.update(project.copy(name = clean, updatedAt = System.currentTimeMillis()))
    }

    suspend fun updateProjectGitHub(
        project: ProjectEntity,
        owner: String,
        repo: String,
        branch: String = "main"
    ) = withContext(Dispatchers.IO) {
        projectDao.update(
            project.copy(
                githubOwner = owner,
                githubRepo = repo,
                defaultBranch = branch,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteProject(project: ProjectEntity) = withContext(Dispatchers.IO) {
        File(project.localPath).deleteRecursively()
        projectDao.delete(project)
    }

    suspend fun listFiles(project: ProjectEntity): List<ProjectFileItem> = withContext(Dispatchers.IO) {
        val root = File(project.localPath)
        if (!root.exists()) return@withContext emptyList()
        val result = mutableListOf<ProjectFileItem>()
        root.walkTopDown()
            .filter { it != root && !it.path.contains("/.git/") }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.relativeTo(root).path })
            .forEach { file ->
                val rel = file.relativeTo(root).path.replace("\\", "/")
                result.add(
                    ProjectFileItem(
                        relativePath = rel,
                        name = file.name,
                        isDirectory = file.isDirectory,
                        sizeBytes = if (file.isFile) file.length() else 0L
                    )
                )
            }
        result
    }

    fun resolveSafeFile(project: ProjectEntity, relativePath: String): File {
        val root = File(project.localPath).canonicalFile
        val normalized = relativePath.trimStart('/', '\\')
        val target = File(root, normalized).canonicalFile
        require(target.path.startsWith(root.path)) { "Invalid file path outside project root" }
        return target
    }

    suspend fun readFile(project: ProjectEntity, relativePath: String): String = withContext(Dispatchers.IO) {
        val file = resolveSafeFile(project, relativePath)
        if (file.exists() && file.isFile) file.readText(Charsets.UTF_8) else ""
    }

    suspend fun writeFile(project: ProjectEntity, relativePath: String, content: String) = withContext(Dispatchers.IO) {
        val file = resolveSafeFile(project, relativePath)
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        projectDao.update(project.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun createFileOrFolder(project: ProjectEntity, relativePath: String, isDir: Boolean) = withContext(Dispatchers.IO) {
        val target = resolveSafeFile(project, relativePath)
        if (isDir) {
            target.mkdirs()
        } else {
            target.parentFile?.mkdirs()
            if (!target.exists()) target.createNewFile()
        }
        projectDao.update(project.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun renameFile(project: ProjectEntity, oldRelPath: String, newRelPath: String): Boolean = withContext(Dispatchers.IO) {
        val oldFile = resolveSafeFile(project, oldRelPath)
        val newFile = resolveSafeFile(project, newRelPath)
        newFile.parentFile?.mkdirs()
        val ok = oldFile.renameTo(newFile)
        if (ok) projectDao.update(project.copy(updatedAt = System.currentTimeMillis()))
        ok
    }

    suspend fun deleteFile(project: ProjectEntity, relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val target = resolveSafeFile(project, relativePath)
        val ok = target.deleteRecursively()
        if (ok) projectDao.update(project.copy(updatedAt = System.currentTimeMillis()))
        ok
            suspend fun deleteMultipleFiles(project: ProjectEntity, relativePaths: List<String>): Int = withContext(Dispatchers.IO) {
        var deleted = 0
        for (path in relativePaths) {
            try {
                val target = resolveSafeFile(project, path)
                if (target.exists() && target.deleteRecursively()) {
                    deleted++
                }
            } catch (_: Exception) { }
        }
        if (deleted > 0) {
            projectDao.update(project.copy(updatedAt = System.currentTimeMillis()))
        }
        deleted
    }

    suspend fun importFilesFromUris(
        project: ProjectEntity,
        uris: List<Uri>,
        targetFolder: String = ""
    ): List<String> = withContext(Dispatchers.IO) {
        val importedPaths = mutableListOf<String>()
        val cleanFolder = targetFolder.trim().trim('/', '\\')

        for (uri in uris) {
            val fileName = getDisplayNameFromUri(uri) ?: "uploaded_${System.currentTimeMillis()}.txt"
            val relPath = if (cleanFolder.isBlank()) fileName else "$cleanFolder/$fileName"
            val targetFile = resolveSafeFile(project, relPath)
            targetFile.parentFile?.mkdirs()

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
                importedPaths.add(relPath)
            }
        }
        if (importedPaths.isNotEmpty()) {
            projectDao.update(project.copy(updatedAt = System.currentTimeMillis()))
        }
        importedPaths
    }

    suspend fun saveContentToExternalUri(content: String, uri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
            output.write(content.toByteArray(Charsets.UTF_8))
            output.flush()
        } ?: error("Phone storage par file save nahi ho saki")
    }

    private fun getDisplayNameFromUri(uri: Uri): String? {
        var name: String? = null
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx)
            }
        }
        return name?.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
    }

    }

    suspend fun exportProjectToZip(project: ProjectEntity): File = withContext(Dispatchers.IO) {
        val root = File(project.localPath)
        val safeName = project.name.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val outFile = File(exportsRoot, "${safeName}_${System.currentTimeMillis()}.zip")
        zipDirectory(root, outFile)
        outFile
    }

    suspend fun backupProject(project: ProjectEntity): File = withContext(Dispatchers.IO) {
        val root = File(project.localPath)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeName = project.name.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val outFile = File(backupsRoot, "${safeName}_backup_$ts.zip")
        zipDirectory(root, outFile)
        outFile
    }

    suspend fun listBackups(): List<File> = withContext(Dispatchers.IO) {
        backupsRoot.listFiles()?.filter { it.extension == "zip" }?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    suspend fun restoreBackup(backupZip: File, projectName: String): ProjectEntity = withContext(Dispatchers.IO) {
        val dir = File(projectsRoot, "Restored_${System.currentTimeMillis()}").apply { mkdirs() }
        FileInputStream(backupZip).use { fis -> unzipStream(fis, dir) }
        val detectedType = detectProjectType(dir)
        val entity = ProjectEntity(
            name = projectName.ifBlank { backupZip.nameWithoutExtension },
            type = detectedType,
            localPath = dir.absolutePath
        )
        val id = projectDao.insert(entity)
        entity.copy(id = id)
    }

    suspend fun importProjectFromZipUri(uri: Uri, projectName: String): ProjectEntity = withContext(Dispatchers.IO) {
        val dir = File(projectsRoot, "Imported_${System.currentTimeMillis()}").apply { mkdirs() }
        context.contentResolver.openInputStream(uri)?.use { input ->
            unzipStream(input, dir)
        } ?: error("Unable to open ZIP file")
        val detectedType = detectProjectType(dir)
        val entity = ProjectEntity(
            name = projectName.ifBlank { "Imported Project" },
            type = detectedType,
            localPath = dir.absolutePath
        )
        val id = projectDao.insert(entity)
        entity.copy(id = id)
    }

    suspend fun buildProjectContextSnapshot(project: ProjectEntity, maxChars: Int = 18000): String = withContext(Dispatchers.IO) {
        val files = listFiles(project).filter { !it.isDirectory }
        val sb = StringBuilder()
        sb.appendLine("PROJECT NAME: ${project.name}")
        sb.appendLine("PROJECT TYPE: ${project.type}")
        sb.appendLine("FILE TREE:")
        files.forEach { sb.appendLine(" - ${it.relativePath} (${it.sizeBytes} bytes)") }
        sb.appendLine("\nKEY FILE CONTENTS:")
        val textExtensions = setOf("kt", "java", "xml", "kts", "gradle", "yml", "yaml", "html", "css", "js", "json", "py", "md", "properties")
        for (item in files) {
            val ext = item.name.substringAfterLast('.', "").lowercase()
            if (ext !in textExtensions || item.sizeBytes > 25_000) continue
            val content = readFile(project, item.relativePath)
            val block = "\n--- FILE: ${item.relativePath} ---\n$content\n"
            if (sb.length + block.length > maxChars) break
            sb.append(block)
        }
        sb.toString()
    }

    fun getAndroidBuildWorkflowYaml(): String = """
name: Android APK Build

on:
  push:
    branches: [ main, master ]
  workflow_dispatch:
    inputs:
      build_type:
        description: 'Build Variant (debug or release)'
        required: true
        default: 'debug'
        type: choice
        options:
          - debug
          - release

jobs:
  build:
    name: Build Android APK
    runs-on: ubuntu-latest

    steps:
      - name: Checkout Repository
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'

      - name: Setup Android SDK
        uses: android-actions/setup-android@v3

      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'

      - name: Ensure Gradle Wrapper
        run: |
          if [ ! -f ./gradlew ]; then
            gradle wrapper --gradle-version 8.9
          fi
          chmod +x ./gradlew

      - name: Decode Release Keystore
        if: ${'$'}{{ github.event.inputs.build_type == 'release' && secrets.KEYSTORE_BASE64 != '' }}
        run: |
          echo "${'$'}{{ secrets.KEYSTORE_BASE64 }}" | base64 --decode > app/release-keystore.jks

      - name: Build Debug APK
        if: ${'$'}{{ github.event.inputs.build_type != 'release' }}
        run: ./gradlew assembleDebug --stacktrace

      - name: Build Release APK
        if: ${'$'}{{ github.event.inputs.build_type == 'release' }}
        env:
          KEYSTORE_FILE: ${'$'}{{ github.workspace }}/app/release-keystore.jks
          KEYSTORE_PASSWORD: ${'$'}{{ secrets.KEYSTORE_PASSWORD }}
          KEY_ALIAS: ${'$'}{{ secrets.KEY_ALIAS }}
          KEY_PASSWORD: ${'$'}{{ secrets.KEY_PASSWORD }}
        run: ./gradlew assembleRelease --stacktrace

      - name: Upload Debug APK Artifact
        if: ${'$'}{{ github.event.inputs.build_type != 'release' }}
        uses: actions/upload-artifact@v4
        with:
          name: app-debug-apk
          path: app/build/outputs/apk/debug/*.apk

      - name: Upload Release APK Artifact
        if: ${'$'}{{ github.event.inputs.build_type == 'release' }}
        uses: actions/upload-artifact@v4
        with:
          name: app-release-apk
          path: app/build/outputs/apk/release/*.apk
""".trimIndent()

    private fun detectProjectType(dir: File): String {
        return when {
            File(dir, "app/build.gradle.kts").exists() || File(dir, "app/build.gradle").exists() -> "ANDROID"
            File(dir, "index.html").exists() -> "WEB"
            File(dir, "main.py").exists() || File(dir, "requirements.txt").exists() -> "PYTHON"
            else -> "ANDROID"
        }
    }

    private fun zipDirectory(sourceDir: File, outputZip: File) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
            sourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val relPath = file.relativeTo(sourceDir).path.replace("\\", "/")
                zos.putNextEntry(ZipEntry(relPath))
                FileInputStream(file).use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    private fun unzipStream(inputStream: java.io.InputStream, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(canonicalDest, entry.name).canonicalFile
                if (!outFile.path.startsWith(canonicalDest.path)) {
                    throw SecurityException("Zip path traversal blocked: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    private fun scaffoldAndroidProject(root: File, appName: String) {
        val pkgSlug = appName.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "myapp" }
        val pkg = "com.generated.$pkgSlug"
        val pkgPath = pkg.replace('.', '/')

        fun put(path: String, text: String) {
            File(root, path).apply {
                parentFile?.mkdirs()
                writeText(text.trimIndent())
            }
        }

        put("settings.gradle.kts", """
            pluginManagement {
                repositories { google(); mavenCentral(); gradlePluginPortal() }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories { google(); mavenCentral() }
            }
            rootProject.name = "$appName"
            include(":app")
        """)

        put("build.gradle.kts", """
            plugins {
                id("com.android.application") version "8.7.3" apply false
                id("org.jetbrains.kotlin.android") version "2.0.21" apply false
                id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
            }
        """)

        put("gradle.properties", """
            org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
            android.useAndroidX=true
            kotlin.code.style=official
        """)

        put("app/build.gradle.kts", """
            plugins {
                id("com.android.application")
                id("org.jetbrains.kotlin.android")
                id("org.jetbrains.kotlin.plugin.compose")
            }
            android {
                namespace = "$pkg"
                compileSdk = 35
                defaultConfig {
                    applicationId = "$pkg"
                    minSdk = 26
                    targetSdk = 35
                    versionCode = 1
                    versionName = "1.0"
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
                kotlinOptions { jvmTarget = "17" }
                buildFeatures { compose = true }
            }
            dependencies {
                val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
                implementation(composeBom)
                implementation("androidx.core:core-ktx:1.15.0")
                implementation("androidx.activity:activity-compose:1.9.3")
                implementation("androidx.compose.ui:ui")
                implementation("androidx.compose.material3:material3")
            }
        """)

        put("app/src/main/AndroidManifest.xml", """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application
                    android:label="$appName"
                    android:theme="@android:style/Theme.Material.NoActionBar">
                    <activity android:name=".MainActivity" android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
        """)

        put("app/src/main/java/$pkgPath/MainActivity.kt", """
            package $pkg

            import android.os.Bundle
            import androidx.activity.ComponentActivity
            import androidx.activity.compose.setContent
            import androidx.compose.foundation.layout.*
            import androidx.compose.material3.*
            import androidx.compose.runtime.*
            import androidx.compose.ui.Alignment
            import androidx.compose.ui.Modifier
            import androidx.compose.ui.unit.dp

            class MainActivity : ComponentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    setContent {
                        MaterialTheme {
                            Surface(modifier = Modifier.fillMaxSize()) {
                                var count by remember { mutableIntStateOf(0) }
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text("$appName", style = MaterialTheme.typography.headlineMedium)
                                    Spacer(Modifier.height(16.dp))
                                    Button(onClick = { count++ }) {
                                        Text("Clicked ${'$'}count times")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        """)

        put(".github/workflows/android-build.yml", getAndroidBuildWorkflowYaml())
    }

    private fun scaffoldWebProject(root: File, name: String) {
        File(root, "index.html").writeText("""
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>$name</title>
              <link rel="stylesheet" href="styles.css" />
            </head>
            <body>
              <main class="card">
                <h1>$name</h1>
                <p id="status">Built with CodeForge AI</p>
                <button id="actionBtn">Click Me</button>
              </main>
              <script src="app.js"></script>
            </body>
            </html>
        """.trimIndent())

        File(root, "styles.css").writeText("""
            body { font-family: system-ui, sans-serif; background: #0f172a; color: #f8fafc; display: grid; place-items: center; min-height: 100vh; margin: 0; }
            .card { background: #1e293b; padding: 2rem; border-radius: 16px; text-align: center; box-shadow: 0 12px 32px rgba(0,0,0,0.4); }
            button { background: #38bdf8; color: #0f172a; border: none; padding: 0.75rem 1.5rem; border-radius: 10px; font-weight: 700; cursor: pointer; }
        """.trimIndent())

        File(root, "app.js").writeText("""
            let clicks = 0;
            document.getElementById('actionBtn').addEventListener('click', () => {
              clicks++;
              document.getElementById('status').textContent = `Button clicked ${'$'}{clicks} times`;
            });
        """.trimIndent())
    }

    private fun scaffoldPythonProject(root: File, name: String) {
        File(root, "main.py").writeText("""
            def main():
                print("Welcome to $name!")

            if __name__ == "__main__":
                main()
        """.trimIndent())
        File(root, "requirements.txt").writeText("# Add Python dependencies here\n")
    }
}
