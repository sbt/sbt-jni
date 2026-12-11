package com.github.sbt.jni
package plugins

import util.CollectionOps
import com.github.sbt.jni.plugins.JniPluginCompat._
import sbt._
import sbt.Keys._
import sbt.io.Path._
import java.io.File

/**
 * Packages libraries built with JniNative.
 */
object JniPackage extends AutoPlugin {

  // JvmPlugin is required or else it will override resource generators when first included
  override def requires = JniNative && plugins.JvmPlugin
  override def trigger = allRequirements

  object autoImport {

    val enableNativeCompilation = settingKey[Boolean](
      "Determines if native compilation is enabled. If not enabled, only pre-compiled libraries in " +
        "`unmanagedNativeDirectories` will be packaged."
    )

    val unmanagedNativeDirectories = settingKey[Seq[File]](
      "Unmanaged directories containing native libraries. The libraries must be regular files " +
        "contained in a subdirectory corresponding to a platform. For example " +
        "`<unmanagedNativeDirectory>/x86_64-linux/libfoo.so` is an unmanaged library for machines having " +
        "the x86_64 architecture and running the Linux kernel."
    )

    val unmanagedPlatformDependentNativeDirectories = settingKey[Seq[(String, File)]](
      "Unmanaged directories containing native libraries. The libraries must be regular files " +
        "contained in a subdirectory corresponding to a platform. For example " +
        "`<unmanagedNativeDirectory>/x86_64-linux/libfoo.so` is an unmanaged library for machines having " +
        "the x86_64 architecture and running the Linux kernel."
    )

    val unmanagedNativeLibraries = taskKey[Seq[(File, String)]](
      "Reads `unmanagedNativeDirectories` and maps libraries to their locations on the classpath " +
        "(i.e. their path in a fat jar)."
    )

    val managedNativeLibraries = taskKey[Seq[(File, String)]](
      "Maps locally built, platform-dependant libraries to their locations on the classpath."
    )

    val nativeLibraries = taskKey[Seq[(File, String)]](
      "All native libraries, managed and unmanaged."
    )

  }
  import autoImport._
  import JniNative.autoImport._
  import CollectionOps._

  lazy val settings: Seq[Setting[?]] = Seq(
    unmanagedNativeDirectories := Seq(baseDirectory.value / "lib_native"),
    unmanagedPlatformDependentNativeDirectories := Seq(nativePlatform.value -> baseDirectory.value / "lib_native"),
    unmanagedNativeLibraries := Def.uncached {
      val mappings: Seq[(File, String)] = unmanagedNativeDirectories.value.flatMap { dir =>
        val files: Seq[File] = (dir ** "*").get().filter(_.isFile)
        files.pair(rebase(dir, "/native"))
      }
      val mappingsPlatform: Seq[(File, String)] = unmanagedPlatformDependentNativeDirectories.value.flatMap { case (platform, dir) =>
        val files: Seq[File] = (dir ** "*").get().filter(_.isFile)
        files.pair(rebase(dir, s"/native/$platform"))
      }
      mappings ++ mappingsPlatform
    },
    managedNativeLibraries := Def.uncached {
      Def
        .taskDyn[Seq[(File, String)]] {
          val enableManaged = enableNativeCompilation.value
          if (enableManaged) Def.task {
            val platform = nativePlatform.value
            nativeCompile.value.map { library => library -> s"/native/$platform/${library.name}" }
          }
          else
            Def.task {
              Seq.empty
            }
        }
        .value
    },
    nativeLibraries := Def.uncached((unmanagedNativeLibraries.value ++ managedNativeLibraries.value).distinctBy(_._2)),
    resourceGenerators += Def.task {
      val libraries: Seq[(File, String)] = nativeLibraries.value
      val resources: Seq[File] = for ((file, path) <- libraries) yield {

        // native library as a managed resource file
        val resource = resourceManaged.value / path

        // copy native library to a managed resource, so that it is always available
        // on the classpath, even when not packaged as a jar
        IO.copyFile(file, resource)
        resource
      }
      resources
    }.taskValue
  )

  override lazy val projectSettings =
    Seq(
      // project-level, so that `enableNativeCompilation := false` applies to both Compile and Test
      enableNativeCompilation := true,
      crossPaths := false // don't add scala version to native jars
    ) ++ inConfig(Compile)(settings) ++ inConfig(Test)(settings)

}
