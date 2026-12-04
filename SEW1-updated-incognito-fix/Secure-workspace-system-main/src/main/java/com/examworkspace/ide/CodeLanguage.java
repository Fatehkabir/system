package com.examworkspace.ide;

import java.util.Locale;

/**
 * Programming languages supported by Keystone's built-in exam Code IDE.
 */
public enum CodeLanguage {

    JAVA("Java", ".java", "Main.java", """
            import java.util.*;

            public class Main {
                public static void main(String[] args) {
                    Scanner sc = new Scanner(System.in);
                    System.out.println("Hello from Java!");
                }
            }
            """),

    PYTHON("Python", ".py", "main.py", """
            def main():
                print("Hello from Python!")

            if __name__ == "__main__":
                main()
            """),

    C("C", ".c", "main.c", """
            #include <stdio.h>

            int main(void) {
                printf("Hello from C!\\n");
                return 0;
            }
            """),

    CPP("C++", ".cpp", "main.cpp", """
            #include <iostream>
            using namespace std;

            int main() {
                cout << "Hello from C++!" << endl;
                return 0;
            }
            """),

    JAVASCRIPT("JavaScript (Node)", ".js", "main.js", """
            const fs = require("fs");
            const input = fs.readFileSync(0, "utf8").trim();

            console.log("Hello from JavaScript!");
            if (input) {
                console.log("Input:", input);
            }
            """);

    private final String displayName;
    private final String extension;
    private final String defaultFileName;
    private final String starterCode;

    CodeLanguage(String displayName, String extension, String defaultFileName, String starterCode) {
        this.displayName = displayName;
        this.extension = extension;
        this.defaultFileName = defaultFileName;
        this.starterCode = starterCode;
    }

    public String displayName() {
        return displayName;
    }

    public String extension() {
        return extension;
    }

    public String defaultFileName() {
        return defaultFileName;
    }

    public String starterCode() {
        return starterCode;
    }

    @Override
    public String toString() {
        return displayName;
    }

    public static boolean isCodeExtension(String fileName) {
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toLowerCase(Locale.ROOT);
        for (CodeLanguage lang : values()) {
            if (lower.endsWith(lang.extension)) {
                return true;
            }
        }
        return false;
    }
}
