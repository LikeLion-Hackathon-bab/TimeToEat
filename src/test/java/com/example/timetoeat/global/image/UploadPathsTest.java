package com.example.timetoeat.global.image;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class UploadPathsTest {
    private static UploadPaths.Owner owner(String url) { return UploadPaths.ownerOf(URI.create(url)); }

    @Test
    void findsKindAndMemberOfUploadPaths() {
        assertEquals(new UploadPaths.Owner(UploadPaths.Kind.ARTICLES, 7), owner("https://cdn.x/articles/7/2026-12-10/a.jpg"));
        assertEquals(new UploadPaths.Owner(UploadPaths.Kind.PROFILES, 7), owner("https://cdn.x/profiles/7/2026-12-10/p.jpg"));
        assertEquals(new UploadPaths.Owner(UploadPaths.Kind.PROFILES, 7), owner("https://s3.x/bucket/profiles/7/d/p.jpg"));
        assertEquals(new UploadPaths.Owner(UploadPaths.Kind.PROFILES, 7), owner("https://cdn.x/%70rofiles/%37/d/p.jpg"));
        assertNull(owner("https://cdn.x/profiles/p.png"));
        assertNull(owner("https://k.kakaocdn.net/dn/abc/img_640x640.jpg"));
        assertNull(owner("https://cdn.x/myprofiles/7/p.jpg"));
    }

    @Test
    void ownerMatchesOnlySameKindAndMember() {
        var o = owner("https://cdn.x/profiles/7/d/p.jpg");
        assertTrue(o.is(UploadPaths.Kind.PROFILES, 7L));
        assertFalse(o.is(UploadPaths.Kind.PROFILES, 8L));
        assertFalse(o.is(UploadPaths.Kind.ARTICLES, 7L));
        assertFalse(o.is(UploadPaths.Kind.PROFILES, null));
    }

    @Test
    void rejectsPathsBrowsersMayReadDifferently() {
        for (String bad : new String[]{"https://cdn.x/profiles/1/../2/p.jpg", "https://cdn.x//profiles/2/p.jpg",
                "https://cdn.x/profiles%2F2%2Fp.jpg", "https://cdn.x/profiles/1/%2e%2e/2/p.jpg", "https://cdn.x/./profiles/2/p.jpg"}) {
            assertFalse(UploadPaths.isCanonicalPath(URI.create(bad)), bad);
        }
        assertTrue(UploadPaths.isCanonicalPath(URI.create("https://cdn.x/profiles/2/d/p.jpg")));
    }
}
