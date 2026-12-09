package com.github.sbt.jni.syntax

import java.nio.file.{Files, Path}
import java.util.Locale

class NativeLoader(nativeLibrary: String) {
  NativeLoader.load(nativeLibrary)
}

object NativeLoader {

  /**
   * System property that overrides the detected [[platform]], e.g. `-Dsbt.jni.platform=armv7l-linux`.
   */
  final val PlatformProperty = "sbt.jni.platform"

  /**
   * Environment variable that overrides the detected [[platform]]; [[PlatformProperty]] takes precedence.
   */
  final val PlatformEnv = "SBT_JNI_PLATFORM"

  /**
   * `<arch>-<kernel>` derived from the given `os.name` and `os.arch` values, normalized to the values `uname -sm` reports.
   */
  private[jni] def platformFromJvm(osName: String, osArch: String): String = {
    def normalize(s: String): String = s.toLowerCase(Locale.ROOT).replaceAll("\\s", "")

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
   * Platform (`<arch>-<kernel>`) used to locate native libraries.
   *
   * If set, the [[PlatformProperty]] system property or the [[PlatformEnv]] environment variable is used as is. If not set, on Windows, derived from
   * normalized `os.name` and `os.arch` JVM properties. On other platforms, derived from `uname -sm`, falling back to the same JVM properties.
   * Evaluated once, on the first packaged library load.
   */
  lazy val platform: String = {
    def normalize(s: String): String = s.toLowerCase(Locale.ROOT).replaceAll("\\s", "")

    val osName = System.getProperty("os.name", "")
    val isWindows = osName.toLowerCase(Locale.ROOT).startsWith("windows")

    def fromJvm: String = platformFromJvm(osName, System.getProperty("os.arch", ""))

    def fromUname: Option[String] =
      try {
        scala.sys.process.Process(Seq("uname", "-sm")).!!.trim.split("\\s+") match {
          case Array(kernel, arch) => Some(normalize(arch) + "-" + normalize(kernel))
          case _                   => None
        }
      } catch {
        case _: Exception => None
      }

    def fromSystem: String = if (isWindows) fromJvm else fromUname.getOrElse(fromJvm)

    def fromOverride: Option[String] =
      Option(System.getProperty(PlatformProperty)).orElse(Option(System.getenv(PlatformEnv))).map(_.trim).filter(_.nonEmpty)

    fromOverride.getOrElse(fromSystem)
  }

  def load(nativeLibrary: String): Unit = {
    def loadPackaged(): Unit = {

      val lib: String = System.mapLibraryName(nativeLibrary)

      val tmp: Path = Files.createTempDirectory("jni-")

      val resourcePath: String = "/native/" + platform + "/" + lib
      val resourceStream = Option(this.getClass.getResourceAsStream(resourcePath)) match {
        case Some(s) => s
        case None    =>
          throw new UnsatisfiedLinkError(
            "Native library " + lib + " (" + resourcePath + ") cannot be found on the classpath."
          )
      }

      val extractedPath = tmp.resolve(lib)

      try {
        Files.copy(resourceStream, extractedPath)
      } catch {
        case ex: Exception => throw new UnsatisfiedLinkError("Error while extracting native library: " + ex)
      } finally {
        resourceStream.close()
      }

      System.load(extractedPath.toAbsolutePath.toString)
    }

    def load(): Unit = try {
      System.loadLibrary(nativeLibrary)
    } catch {
      case _: UnsatisfiedLinkError => loadPackaged()
    }

    load()
  }
}
