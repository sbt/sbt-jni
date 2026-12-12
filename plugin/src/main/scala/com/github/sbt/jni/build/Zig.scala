package com.github.sbt.jni
package build

import sbt._

import java.io.File
import scala.sys.process._

class Zig(protected val configuration: Seq[String]) extends BuildTool {

  val name: String = Zig.name

  def detect(baseDirectory: File): Boolean =
    baseDirectory.list().contains("build.zig")

  protected def templateMappings: List[(String, String)] = List(
    "/com/github/sbt/jni/templates/build.zig" -> "build.zig"
  )

  def getInstance(baseDirectory: File, buildDirectory: File, logger: sbt.Logger, multipleOutputs: Boolean): Instance =
    new ZigInstance(baseDirectory, buildDirectory, logger, multipleOutputs)

  class ZigInstance(
    protected val baseDirectory: File,
    protected val buildDirectory: File,
    protected val logger: sbt.Logger,
    protected val multipleOutputs: Boolean
  ) extends super.Instance {
    // zig reports progress and warnings on stderr, don't log them as errors
    protected val log: ProcessLogger = new ProcessLogger {
      def out(s: => String): Unit = logger.info(s)
      def err(s: => String): Unit = logger.warn(s)
      def buffer[T](f: => T): T = f
    }

    // keep zig's local cache out of the source tree
    protected def cacheDirectory: File = buildDirectory / "zig-cache"

    // the template locates the JNI headers via JAVA_HOME, default it to the JDK sbt runs on
    protected def environment: Seq[(String, String)] =
      if (sys.env.contains("JAVA_HOME")) Nil
      else Seq("JAVA_HOME" -> System.getProperty("java.home"))

    def clean(): Unit = IO.delete(cacheDirectory)

    def library(targetDirectory: File): List[File] = {
      val command = Seq(
        "zig",
        "build",
        "install",
        "--prefix",
        targetDirectory.getAbsolutePath,
        "--cache-dir",
        cacheDirectory.getAbsolutePath
      ) ++ configuration

      val ev = Process(command, baseDirectory, environment*) ! log
      if (ev != 0) sys.error(s"Building native library failed. Exit code: $ev")

      // shared libraries are installed into <prefix>/lib, on Windows into <prefix>/bin
      val products: List[File] =
        (targetDirectory ** ("*.so" | "*.dylib" | "*.dll")).get().filter(_.isFile).toList

      validate(products, multipleOutputs, logger)
    }
  }
}

object Zig {
  val name: String = "Zig"
  val DEFAULT_CONFIGURATION = Seq("-Doptimize=ReleaseFast")

  /**
   * List of `zig build` parameters passed, install prefix and cache directory are not configurable.
   */
  def make(configuration: Seq[String] = DEFAULT_CONFIGURATION): BuildTool = new Zig(configuration)

  /**
   * Zig build tool, with the `ReleaseFast` optimization mode.
   */
  lazy val release: BuildTool = make()
}
