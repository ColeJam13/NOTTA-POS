package com.notapos.testsupport;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for TestDatabase: which PostgreSQL the tests run on, and that it is
 * decided in one place.
 *
 * No database is started here. These check the rule that picks the version,
 * and read the test files themselves to see that no test starts a database
 * of its own.
 *
 * @author CJ
 */
class TestDatabaseTest {

    // ------------------------------------------------------------------
    // Picking the version
    // ------------------------------------------------------------------

    @Test
    void testVersion_WhenNothingIsSet_ShouldBeSixteen() {
        // WHAT: Test the version when neither the -D setting nor the environment variable is given
        // WHY: Plain "mvn test" on the owner's laptop must keep running what it always ran

        assertEquals("16", TestDatabase.versionFrom(null, null));
        assertEquals("16", TestDatabase.DEFAULT_VERSION);
    }

    @Test
    void testVersion_ShouldComeFromTheSettingOrTheEnvironment_AndTheSettingWins() {
        // WHAT: Test the two ways of asking for a version, alone and together
        // WHY: CI sets the environment variable; a person at a terminal types -D. Typing one
        //      on a machine that also has the other set must do what was typed.

        assertEquals("18", TestDatabase.versionFrom("18", null));
        assertEquals("18", TestDatabase.versionFrom(null, "18"));
        assertEquals("17", TestDatabase.versionFrom("17", "18"));
        // A full version picks that exact release
        assertEquals("18.7", TestDatabase.versionFrom("18.7", null));
    }

    @Test
    void testVersion_ShouldTreatAnEmptySettingAsNotSet() {
        // WHAT: Test a setting that is there but empty, or only spaces
        // WHY: CI writes the variable from a list of versions. A job that is not part of that
        //      list gets an empty value, which must mean "the usual one", not an image named
        //      "postgres:-alpine".

        assertEquals("16", TestDatabase.versionFrom("", ""));
        assertEquals("16", TestDatabase.versionFrom("   ", null));
        assertEquals("18", TestDatabase.versionFrom("", "18"));
        assertEquals("18", TestDatabase.versionFrom(" 18 ", null));
    }

    @Test
    void testVersion_ShouldRefuseAnythingThatIsNotAVersionNumber() {
        // WHAT: Test a setting holding an image name, a word, or half a version
        // WHY: The value is pasted into an image name. A mistake should stop the tests with a
        //      sentence that names the setting, not with a Docker error about a missing image.

        for (String wrong : List.of("postgres:18", "18-alpine", "latest", "18.", ".7", "18 7")) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> TestDatabase.versionFrom(wrong, null), "\"" + wrong + "\" was accepted");
            assertTrue(refused.getMessage().contains(TestDatabase.VERSION_SETTING), refused.getMessage());
            assertTrue(refused.getMessage().contains(wrong), refused.getMessage());
        }
    }

    @Test
    void testImage_ShouldBeTheAlpineBuildOfTheVersion() {
        // WHAT: Test the image name the containers are made from
        // WHY: It is what Docker is asked for. (This reads the real settings, so it holds
        //      whichever version this run was asked to use.)

        assertEquals("postgres:" + TestDatabase.version() + "-alpine", TestDatabase.image());
    }

    // ------------------------------------------------------------------
    // One place
    // ------------------------------------------------------------------

    @Test
    void testNoOtherTestFile_ShouldStartADatabaseContainerOfItsOwn() throws IOException {
        // WHAT: Read every file under src/test/java and look for one that makes a PostgreSQL
        //       container itself, or writes a PostgreSQL image name
        // WHY: The image used to be named in three classes. A fourth that named its own would
        //      stay on that version in both of CI's runs, and nothing would say so. A new test
        //      that needs a database asks TestDatabase.newContainer(...) for it.

        String makingOne = "new PostgreSQLContainer(";
        String namingAnImage = "\"postgres:";

        Path tests = Path.of("src/test/java");                          // Tests run in backend/
        assertTrue(Files.isDirectory(tests), "expected to be run from the backend folder, but there is no " + tests);

        List<String> offenders;
        try (Stream<Path> files = Files.walk(tests)) {
            offenders = files
                    .filter(file -> file.toString().endsWith(".java"))
                    // The one place itself, and this file, which has to spell out what it looks for
                    .filter(file -> !file.endsWith("TestDatabase.java") && !file.endsWith("TestDatabaseTest.java"))
                    .filter(file -> {
                        String text = read(file);
                        return text.contains(makingOne) || text.contains(namingAnImage);
                    })
                    .map(Path::toString)
                    .sorted()
                    .toList();
        }

        assertEquals(List.of(), offenders,
                "These test files start a PostgreSQL container or name its image themselves. "
                        + "Use TestDatabase.newContainer(...) so they run on the version the tests were asked for");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException problem) {
            throw new IllegalStateException("could not read " + file, problem);
        }
    }
}
