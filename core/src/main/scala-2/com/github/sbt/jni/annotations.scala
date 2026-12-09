package com.github.sbt.jni

import scala.language.experimental.macros
import scala.reflect.macros.whitebox.Context
import scala.annotation.StaticAnnotation
import scala.annotation.compileTimeOnly

class nativeLoaderAnnotationMacro(val c: Context) {

  def impl(annottees: c.Expr[Any]*): c.Expr[Any] = {
    import c.universe._

    val nativeLibrary: String = c.prefix.tree match {
      case Apply(_, List(Literal(Constant(x: String)))) => x
      case Apply(_, xs :: tail)                         => c.abort(xs.pos, "Native library must be a constant.")
      case t                                            => c.abort(t.pos, "Native library not specified.")
    }

    def inject(annottees: List[Tree]): List[Tree] = annottees match {

      case ClassDef(mods, name, tparams, Template(parents, self, body)) :: tail =>
        val extra = q"""
        {
          ${name.toTermName}
        }
        """

        val module: List[Tree] = tail match {
          case Nil   => inject(List(q"""object ${name.toTermName}"""))
          case other => inject(other)
        }

        ClassDef(mods, name, tparams, Template(parents, self, body :+ extra)) :: module

      // q"$mods object $name extends ..$parents {$self => ..$body }" :: Nil =>
      case ModuleDef(mods, name, Template(parents, self, body)) :: Nil =>
        val extra = q"""
          {
            def loadPackaged(): Unit = {
              import java.nio.file.{Files, Path}

              val lib: String = System.mapLibraryName($nativeLibrary)

              val tmp: Path = Files.createTempDirectory("jni-")
              val plat: String = {
                def normalize(s: String): String = s.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s", "")

                val osName = System.getProperty("os.name", "")
                val isWindows = osName.toLowerCase(java.util.Locale.ROOT).startsWith("windows")

                def fromJvm: String = {
                  val os = normalize(osName)
                  val kernel =
                    if (os.startsWith("windows")) "windows"
                    else if (os.startsWith("mac")) "darwin"
                    else if (os.startsWith("linux")) "linux"
                    else os
                  // normalized to the values `uname -m` reports
                  val arch = normalize(System.getProperty("os.arch", "")) match {
                    case "amd64" | "x86_64"                        => "x86_64"
                    case "aarch64" | "arm64" if kernel == "darwin" => "arm64"
                    case "aarch64" | "arm64"                       => "aarch64"
                    case other                                     => other
                  }
                  arch + "-" + kernel
                }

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

                // -Dsbt.jni.platform / SBT_JNI_PLATFORM override the detected platform
                def fromOverride: Option[String] =
                  Option(System.getProperty("sbt.jni.platform"))
                    .orElse(Option(System.getenv("SBT_JNI_PLATFORM")))
                    .map(_.trim)
                    .filter(_.nonEmpty)

                fromOverride.getOrElse(fromSystem)
              }

              val resourcePath: String = "/native/" + plat + "/" + lib
              val resourceStream = Option($name.getClass.getResourceAsStream(resourcePath)) match {
                case Some(s) => s
                case None => throw new UnsatisfiedLinkError(
                  "Native library " + lib + " (" + resourcePath + ") cannot be found on the classpath.")
              }

              val extractedPath = tmp.resolve(lib)

              try {
                Files.copy(resourceStream, extractedPath)
              } catch {
                case ex: Exception => throw new UnsatisfiedLinkError(
                  "Error while extracting native library: " + ex)
              } finally {
                resourceStream.close()
              }

              System.load(extractedPath.toAbsolutePath.toString)
            }

            def load(): Unit = try {
              System.loadLibrary($nativeLibrary)
            } catch {
              case _: UnsatisfiedLinkError => loadPackaged()
            }

            load()
          }
          """

        ModuleDef(mods, name, Template(parents, self, body :+ extra)) :: Nil

      case _ =>
        c.abort(c.enclosingPosition, "nativeLoader can only be annotated to classes and singleton objects")

    }

    val outputs = inject(annottees.map(_.tree).toList)

    val result: Tree = Block(outputs, Literal(Constant(())))

    c.Expr[Any](result)
  }

}

@compileTimeOnly("Macro Paradise must be enabled to apply annotation.")
class nativeLoader(nativeLibrary: String) extends StaticAnnotation {
  def macroTransform(annottees: Any*): Any = macro nativeLoaderAnnotationMacro.impl
}
