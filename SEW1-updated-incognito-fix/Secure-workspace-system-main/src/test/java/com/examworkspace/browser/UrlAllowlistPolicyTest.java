package com.examworkspace;

import com.examworkspace.browser.UrlAllowlistPolicy;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

public class UrlAllowlistPolicyTest {

    @Test
    void testExplicitlyAllowedUrl() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.EXACT_URL,
                        "https://www.wikipedia.org/wiki/Computer_science",
                        "https",
                        false,
                        true)));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://www.wikipedia.org/wiki/Computer_science", policy));
    }

    @Test
    void testDisallowedDomain() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.HOST,
                        "wikipedia.org",
                        "https",
                        false,
                        false)));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://example.com", policy));
    }

    @Test
    void testDisallowedPathOnApprovedDomain() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.PATH_PREFIX,
                        "https://docs.oracle.com/en/java/",
                        "https",
                        false,
                        false)));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://docs.oracle.com/en/java/intro.html", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://docs.oracle.com/en/python/intro.html", policy));
    }

    @Test
    void testUnauthorizedSubdomainAndMisleadingHost() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.HOST,
                        "wikipedia.org",
                        "https",
                        false,
                        false)));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://evil-wikipedia.org", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://www.wikipedia.org.evil.com", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://wikipedia.org@evil.com", policy));
    }

    @Test
    void testCaseNormalizationTrailingDotAndDotSegments() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.HOST,
                        "wikipedia.org",
                        "https",
                        false,
                        false)));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://WIKIPEDIA.ORG./wiki/Computer_science", policy));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://www.wikipedia.org/./wiki/Computer_science", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://wikipedia.org.evil/", policy));
    }

    @Test
    void testHttpsRequiredAndUnapprovedScheme() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.HOST,
                        "docs.oracle.com",
                        "https",
                        false,
                        false)));
        assertFalse(UrlAllowlistPolicy.isAllowed("http://docs.oracle.com/en/java/", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("javascript:alert(1)", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("data:text/html,<script>", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("file:///etc/passwd", policy));
    }

    @Test
    void testRedirectFromAllowedToDisallowedUrl() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.ORIGIN,
                        "https://docs.oracle.com",
                        "https",
                        false,
                        false)));
        assertTrue(UrlAllowlistPolicy.isAllowed("https://docs.oracle.com/en/java/", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("https://example.com/redirect", policy));
    }

    @Test
    void testSpecialPagesBlocked() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.ORIGIN,
                        "https://example.com",
                        "https",
                        false,
                        false)));
        assertFalse(UrlAllowlistPolicy.isAllowed("about:blank", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("chrome://newtab", policy));
        assertFalse(UrlAllowlistPolicy.isAllowed("chrome://settings", policy));
    }

    @Test
    void testPolicySerializationRoundTrip() {
        UrlAllowlistPolicy policy = new UrlAllowlistPolicy(true, true, true,
                java.util.List.of(new UrlAllowlistPolicy.Rule(
                        UrlAllowlistPolicy.Rule.Type.HOST,
                        "wikipedia.org",
                        "https",
                        true,
                        false)));
        String serialized = policy.serialize();
        UrlAllowlistPolicy roundTrip = UrlAllowlistPolicy.parse(serialized);
        assertEquals(policy.enabled(), roundTrip.enabled());
        assertEquals(policy.enforceHttps(), roundTrip.enforceHttps());
        assertTrue(UrlAllowlistPolicy.isAllowed("https://en.wikipedia.org/wiki/Example", roundTrip));
    }
}

















































