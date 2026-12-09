package com.github.sbt.jni.plugins

import org.scalatest.matchers.must.Matchers
import org.scalatest.wordspec.AnyWordSpec

class JniNativePlatformSpec extends AnyWordSpec with Matchers {
  private val cases = Seq(
    ("Linux", "amd64", "x86_64-linux"),
    ("Linux", "x86_64", "x86_64-linux"),
    ("Linux", "aarch64", "aarch64-linux"),
    ("Mac OS X", "x86_64", "x86_64-darwin"),
    ("Mac OS X", "aarch64", "arm64-darwin"),
    ("Windows 11", "amd64", "x86_64-windows"),
    ("Windows Server 2022", "amd64", "x86_64-windows"),
    ("Windows 11", "aarch64", "aarch64-windows"),
    // unknown values are passed through, not coerced
    ("Linux", "arm", "arm-linux"),
    ("Linux", "ppc64le", "ppc64le-linux"),
    ("FreeBSD", "amd64", "x86_64-freebsd"),
    ("SunOS", "sparcv9", "sparcv9-sunos")
  )

  private def overridden: Boolean =
    Option(System.getProperty("sbt.jni.platform")).exists(_.trim.nonEmpty) || Option(System.getenv("SBT_JNI_PLATFORM")).exists(_.trim.nonEmpty)

  "JniNative.nativePlatformFromJvm" should {
    cases.foreach { case (osName, osArch, expected) =>
      s"map $osName / $osArch to $expected" in {
        JniNative.nativePlatformFromJvm(osName, osArch) mustBe expected
      }
    }
  }

  "JniNative.nativePlatformSystem" should {
    "be a single <arch>-<kernel> pair" in {
      assume(!overridden, "sbt.jni.platform / SBT_JNI_PLATFORM is set")
      (JniNative.nativePlatformSystem must fullyMatch).regex("[a-z0-9_.]+-[a-z0-9_.]+")
    }

    "be derived from os.name / os.arch on Windows, without uname" in {
      assume(!overridden, "sbt.jni.platform / SBT_JNI_PLATFORM is set")
      val osName = System.getProperty("os.name", "")
      assume(osName.toLowerCase(java.util.Locale.ROOT).startsWith("windows"), "not running on Windows")
      JniNative.nativePlatformSystem mustBe JniNative.nativePlatformFromJvm(osName, System.getProperty("os.arch", ""))
      JniNative.nativePlatformSystem must endWith("-windows")
    }
  }
}
