package com.github.sbt.jni
package plugins

import build._
import com.github.sbt.jni.plugins.JniPluginCompat._
import sbt._
import sbt.Keys._

/**
 * Wraps a native build system in sbt tasks.
 */
object JniNative extends AutoPlugin {

  object autoImport {

    // Main task, inspect this first
    val nativeCompile = taskKey[Seq[File]](
      "Builds a native library by calling the native build tool."
    )

    val nativePlatform = settingKey[String](
      "Platform (architecture-kernel) of the system this build is running on."
    )

    /**
     * System property that overrides the platform, e.g. `sbt -Dsbt.jni.platform=x86_64-windows`.
     */
    final val NativePlatformProperty = "sbt.jni.platform"

    /**
     * Environment variable that overrides the platform; [[NativePlatformProperty]] takes precedence.
     */
    final val NativePlatformEnv = "SBT_JNI_PLATFORM"

    val nativePlatformOverride = settingKey[Option[String]](
      "Platform that overrides the detected one, both for the build (`nativePlatform`) and for the runtime loader of forked `run` and `test` " +
        "(passed as `-Dsbt.jni.platform=<platform>`). Defaults to the `sbt.jni.platform` system property or the `SBT_JNI_PLATFORM` " +
        "environment variable, if set."
    )

    val nativeBuildTool = taskKey[BuildTool](
      "The build tool to be used when building a native library."
    )

    val nativeInit = inputKey[Seq[File]](
      "Initialize a native build script from a template."
    )

    val nativeMultipleOutputs = taskKey[Boolean](
      "Enable multiple native outputs support. Disabled by default."
    )

  }
  import autoImport._

  /**
   * `<arch>-<kernel>` derived from the given `os.name` and `os.arch` values, normalized to the values `uname -sm` reports.
   */
  private[jni] def nativePlatformFromJvm(osName: String, osArch: String): String = {
    def normalize(s: String): String = s.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s", "")

    val os = normalize(osName)
    val kernel =
      if (os.startsWith("windows")) "windows"
      else if (os.startsWith("mac")) "darwin"
      else if (os.startsWith("linux")) "linux"
      else os
    // normalized to the values `uname -m` reports
    val arch = normalize(osArch) match {
      case "amd64" | "x86_64"                        => "x86_64"
      case "aarch64" | "arm64" if kernel == "darwin" => "arm64"
      case "aarch64" | "arm64"                       => "aarch64"
      case other                                     => other
    }
    arch + "-" + kernel
  }

  /**
   * Platform (`<arch>-<kernel>`) of the JVM running sbt, ignoring the override.
   *
   * On Windows, derived from normalized `os.name` and `os.arch` JVM properties. On other platforms, derived from `uname -sm`, falling back to the
   * same JVM properties.
   */
  private[jni] def nativePlatformSystem: String = {
    def normalize(s: String): String = s.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s", "")

    val osName = System.getProperty("os.name", "")
    val isWindows = osName.toLowerCase(java.util.Locale.ROOT).startsWith("windows")

    def fromJvm: String = nativePlatformFromJvm(osName, System.getProperty("os.arch", ""))

    def fromUname: Option[String] =
      try {
        scala.sys.process.Process(Seq("uname", "-sm")).!!.trim.split("\\s+") match {
          case Array(kernel, arch) => Some(normalize(arch) + "-" + normalize(kernel))
          case _                   => None
        }
      } catch {
        case _: Exception => None
      }

    if (isWindows) fromJvm else fromUname.getOrElse(fromJvm)
  }

  val nativeBuildToolInstance = taskKey[BuildTool#Instance]("Get an instance of the current native build tool.")

  lazy val settings: Seq[Setting[?]] = Seq(
    // must match `com.github.sbt.jni.syntax.NativeLoader.platform` (and the scala-2 `@nativeLoader` macro) of project `core`
    nativePlatform := nativePlatformOverride.value.getOrElse(nativePlatformSystem),
    nativeCompile / sourceDirectory := sourceDirectory.value / "native",
    nativeCompile / target := target.value / "native" / nativePlatform.value,
    nativeBuildTool := Def.uncached {
      val tools = BuildTool.buildTools.values.toList

      val src = (nativeCompile / sourceDirectory).value

      val tool = if (src.exists && src.isDirectory) {
        tools.find(t => t.detect(src))
      } else {
        None
      }
      tool.getOrElse(
        sys.error(
          "No supported native build tool detected. " +
            s"Check that the setting 'nativeCompile / sourceDirectory' (currently set to $src) " +
            "points to a directory containing a supported build script. Supported build tools are: " +
            tools.map(_.name).mkString(",")
        )
      )
    },
    nativeMultipleOutputs := Def.uncached(false),
    nativeBuildToolInstance := Def.uncached {
      val tool = nativeBuildTool.value
      val srcDir = (nativeCompile / sourceDirectory).value
      val buildDir = (nativeCompile / target).value / "build"
      IO.createDirectory(buildDir)
      tool.getInstance(
        baseDirectory = srcDir,
        buildDirectory = buildDir,
        logger = streams.value.log,
        multipleOutputs = nativeMultipleOutputs.value
      )
    },
    nativeCompile / clean := Def.uncached {
      val log = streams.value.log

      log.debug("Cleaning native build")
      try {
        val toolInstance = nativeBuildToolInstance.value
        toolInstance.clean()
      } catch {
        case ex: Exception =>
          log.debug(s"Native cleaning failed: $ex")
      }

    },
    nativeCompile := Def.uncached {
      val tool = nativeBuildTool.value
      val toolInstance = nativeBuildToolInstance.value
      val targetDir = (nativeCompile / target).value / "bin"
      val log = streams.value.log

      IO.createDirectory(targetDir)

      log.info(s"Building library with native build tool ${tool.name}")
      val libs = toolInstance.library(targetDir)
      log.success(s"Libraries built in ${libs.map(_.getAbsolutePath).mkString(", ")}")
      libs
    },

    // also clean native sources
    clean := Def.uncached {
      clean.dependsOn(nativeCompile / clean).value
    },
    nativeInit := {
      import complete.DefaultParsers._

      val log = streams.value.log

      def getTool(toolName: String): BuildTool = BuildTool.buildTools.getOrElse(
        toolName.toLowerCase,
        sys.error("Unsupported build tool: " + toolName)
      )

      val args = spaceDelimited("<tool> [<libname>]").parsed.toList

      val (tool: BuildTool, lib: String) = args match {
        case Nil                  => sys.error("Invalid arguments.")
        case tool :: Nil          => (getTool(tool), name.value)
        case tool :: lib :: other => (getTool(tool), lib)
      }

      log.info(s"Initializing native build with ${tool.name} configuration")
      val files = tool.initTemplate((nativeCompile / sourceDirectory).value, lib)
      files.foreach { file =>
        log.info("Wrote to " + file.getAbsolutePath)
      }
      files
    }
  )

  override lazy val projectSettings = settings

}
