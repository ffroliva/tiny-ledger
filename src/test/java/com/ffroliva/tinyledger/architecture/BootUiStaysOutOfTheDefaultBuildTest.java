package com.ffroliva.tinyledger.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * BootUI's console answers on loopback without authentication, so it must never ship in the image. The
 * starter is declared only inside the non-default {@code bootui} Maven profile; nothing else stopped it
 * moving into the default build.
 */
class BootUiStaysOutOfTheDefaultBuildTest {

    private static final String STARTER = "com.julien-dubois.bootui:bootui-spring-boot-starter";

    /** Root package of the starter, read from {@code bootui-spring-boot-starter-2.8.0.jar}. */
    private static final String BOOTUI_PACKAGE = "io.github.jdubois.bootui";

    @Test
    void bootUiIsOnlyInItsOptInProfile() throws IOException {
        try (InputStream pom = Files.newInputStream(Path.of("pom.xml"))) {
            assertThat(BootUiPomScan.bootUiDependenciesInTheDefaultBuild(pom))
                    .as("BootUI dependencies that the default build would ship")
                    .isEmpty();
        }
    }

    @Test
    void aBootUiDependencyInTheDefaultBuildIsReported() {
        assertThat(scan("""
                <project><dependencies>
                  <dependency>
                    <groupId>com.julien-dubois.bootui</groupId>
                    <artifactId>bootui-spring-boot-starter</artifactId>
                  </dependency>
                </dependencies></project>
                """)).containsExactly(STARTER);
    }

    @Test
    void aBootUiDependencyInAProfileThatIsActiveByDefaultIsReported() {
        assertThat(scan("""
                <project><profiles><profile>
                  <id>bootui</id>
                  <activation><activeByDefault>true</activeByDefault></activation>
                  <dependencies>
                    <dependency>
                      <groupId>com.julien-dubois.bootui</groupId>
                      <artifactId>bootui-spring-boot-starter</artifactId>
                    </dependency>
                  </dependencies>
                </profile></profiles></project>
                """)).containsExactly(STARTER);
    }

    @Test
    void aBootUiDependencyInAnotherProfileIsReported() {
        assertThat(scan("""
                <project><profiles><profile>
                  <id>release</id>
                  <dependencies>
                    <dependency>
                      <groupId>com.julien-dubois.bootui</groupId>
                      <artifactId>bootui-spring-boot-starter</artifactId>
                    </dependency>
                  </dependencies>
                </profile></profiles></project>
                """)).containsExactly(STARTER);
    }

    @Test
    void aBootUiDependencyInItsOptInProfileIsAccepted() {
        assertThat(scan("""
                <project><profiles><profile>
                  <id>bootui</id>
                  <dependencies>
                    <dependency>
                      <groupId>com.julien-dubois.bootui</groupId>
                      <artifactId>bootui-spring-boot-starter</artifactId>
                    </dependency>
                  </dependencies>
                </profile></profiles></project>
                """)).isEmpty();
    }

    @Test
    void noBootUiClassIsOnTheDefaultClasspath() {
        assertThat(isLoadable(BOOTUI_PACKAGE + ".autoconfigure.BootUiActivation"))
                .as("%s.* must not be on the default test classpath", BOOTUI_PACKAGE)
                .isFalse();
        assertThat(BootUiStaysOutOfTheDefaultBuildTest.class
                        .getClassLoader()
                        .getResource(BOOTUI_PACKAGE.replace('.', '/')))
                .as("package directory %s on the classpath", BOOTUI_PACKAGE)
                .isNull();
    }

    private static java.util.List<String> scan(String pom) {
        return BootUiPomScan.bootUiDependenciesInTheDefaultBuild(
                new ByteArrayInputStream(pom.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean isLoadable(String className) {
        try {
            Class.forName(className, false, BootUiStaysOutOfTheDefaultBuildTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
