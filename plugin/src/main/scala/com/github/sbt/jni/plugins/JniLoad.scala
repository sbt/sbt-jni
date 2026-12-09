package com.github.sbt.jni
package plugins

import com.github.sbt.jni.plugins.JniPluginCompat._
import sbt._
import sbt.Keys._

object JniLoad extends AutoPlugin {

  override def requires = empty
  override def trigger = allRequirements

  object autoImport {

    val sbtJniCoreScope = settingKey[sbt.librarymanagement.Configuration](
      """
        |Defines the sbt-jni-core dependency scope. The default value is set to Provided.
        |Should be set to Compile to enable Scala 3.x compatible syntax).
      """.stripMargin
    )

  }

  import autoImport._
  import JniNative.autoImport.{nativePlatformOverride, NativePlatformEnv, NativePlatformProperty}

  // JniLoad is enabled on every project, so the default is defined even where JniNative is not
  override def globalSettings: Seq[Setting[?]] = Seq(
    nativePlatformOverride := Option(System.getProperty(NativePlatformProperty))
      .orElse(Option(System.getenv(NativePlatformEnv)))
      .map(_.trim)
      .filter(_.nonEmpty)
  )

  // pass the override to the runtime loader of forked JVMs; non-forked ones share the system properties of sbt
  private def platformJavaOptions(platform: Option[String]): Seq[String] =
    platform.toSeq.map(p => s"-D$NativePlatformProperty=$p")

  lazy val settings: Seq[Setting[?]] = Seq(
    sbtJniCoreScope := Provided,
    Compile / run / javaOptions ++= platformJavaOptions(nativePlatformOverride.value),
    Test / javaOptions ++= platformJavaOptions(nativePlatformOverride.value),
    // Macro Paradise plugin and dependencies are needed to expand annotation macros.
    // Once expanded however, downstream projects don't need these dependencies anymore
    // (hence the "Provided" configuration).
    libraryDependencies ++= {
      CrossVersion.partialVersion(scalaVersion.value) match {
        case Some((2, n)) if n >= 13 => Seq()
        case Some((2, n))            =>
          Seq(compilerPlugin(("org.scalamacros" % "paradise" % ProjectVersion.MacrosParadise).cross(CrossVersion.full)))
        case _ => Seq()
      }
    },
    Compile / scalacOptions ++= Def.uncached {
      CrossVersion.partialVersion(scalaVersion.value) match {
        case Some((2, n)) if n >= 13 => Seq("-Ymacro-annotations")
        case _                       => Seq()
      }
    },
    libraryDependencies ++= {
      CrossVersion.partialVersion(scalaVersion.value) match {
        case Some((2, n)) => Seq("org.scala-lang" % "scala-reflect" % scalaVersion.value % Provided)
        case _            => Seq()
      }
    },
    libraryDependencies += "com.github.sbt" %% "sbt-jni-core" % ProjectVersion.Core % sbtJniCoreScope.value
  )

  override def projectSettings = settings

}
