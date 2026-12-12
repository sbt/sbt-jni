package com.github.sbt.jni.build

import sbt._

import java.io.File
import scala.sys.process._

class Cargo(protected val configuration: Seq[String], protected val command: String) extends BuildTool {

  def this(configuration: Seq[String]) = this(configuration, Cargo.DEFAULT_COMMAND)

  val name: String = Cargo.name

  def detect(baseDirectory: File): Boolean =
    baseDirectory.list().contains("Cargo.toml")

  protected def templateMappings: List[(String, String)] = List(
    "/com/github/sbt/jni/templates/Cargo.toml" -> "Cargo.toml"
  )

  def release: Boolean = configuration.exists(_.toLowerCase.contains("release"))

  /**
   * Target triple passed via `--target <triple>` or `--target=<triple>`, if any. When set, Cargo places artifacts into
   * `<target-dir>/<triple>/<profile>`.
   */
  def target: Option[String] =
    configuration
      .sliding(2)
      .collectFirst { case Seq("--target", t) => t }
      .orElse(configuration.collectFirst { case s if s.startsWith("--target=") => s.stripPrefix("--target=") })

  def getInstance(baseDirectory: File, buildDirectory: File, logger: sbt.Logger, multipleOutputs: Boolean): Instance =
    new CargoInstance(baseDirectory, logger, multipleOutputs)

  class CargoInstance(protected val baseDirectory: File, protected val logger: sbt.Logger, protected val multipleOutputs: Boolean)
      extends super.Instance {
    // IntelliJ friendly logger, IntelliJ doesn't start tests if a line is printed as "error", which Cargo does for regular output
    protected val log: ProcessLogger = new ProcessLogger {
      def out(s: => String): Unit = logger.info(s)
      def err(s: => String): Unit = logger.warn(s)
      def buffer[T](f: => T): T = f
    }

    def clean(): Unit = Process(s"$command clean", baseDirectory) ! log

    def library(targetDirectory: File): List[File] = {
      val configurationString = (configuration ++ Seq("--target-dir", targetDirectory.getAbsolutePath.backslashed)).mkString(" ").trim
      val ev =
        Process(
          s"$command build $configurationString",
          baseDirectory
        ) ! log
      if (ev != 0) sys.error(s"Building native library failed. Exit code: $ev")

      val profileDir = if (release) "release" else "debug"
      val outputDir = target.fold(targetDirectory)(targetDirectory / _) / profileDir
      val products: List[File] =
        (outputDir * ("*.so" | "*.dylib" | "*.dll")).get().filter(_.isFile).toList

      validate(products, multipleOutputs, logger)
    }
  }
}

object Cargo {
  val name: String = "Cargo"
  val DEFAULT_COMMAND: String = "cargo"
  val DEFAULT_CONFIGURATION = Seq("--release")

  /**
   * List of cargo parameters passed, target-dir is not configurable.
   *
   * @param command
   *   the executable to invoke instead of `cargo`, i.e. `cross` (https://github.com/cross-rs/cross)
   */
  def make(configuration: Seq[String] = DEFAULT_CONFIGURATION, command: String = DEFAULT_COMMAND): BuildTool =
    new Cargo(configuration, command)

  /**
   * Cargo build tool that uses cross (https://github.com/cross-rs/cross) to build for the given target triple.
   */
  def cross(target: String, configuration: Seq[String] = DEFAULT_CONFIGURATION): BuildTool =
    make(configuration ++ Seq("--target", target), "cross")

  /**
   * Cargo build tool, with the `--release` flag.
   */
  lazy val release: BuildTool = make()
}
