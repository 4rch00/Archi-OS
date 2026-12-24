package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** Where a source module may send a request: every rejection, and the one thing that is accepted. */
class MusicModuleSourceRulesTest {
    private val allowed = setOf("api.example.com", "cdn.example.org")

    private fun verdict(url: String, hosts: Set<String> = allowed) = MusicModuleHostRules.check(url, hosts)

    @Test
    fun aDeclaredHttpsHostIsAccepted() {
        assertEquals(MusicSourceUrlVerdict.OK, verdict("https://api.example.com/search?q=a%20b"))
        assertEquals(MusicSourceUrlVerdict.OK, verdict("https://cdn.example.org/a.flac"))
        // explicit default port, mixed case and a fragment do not matter
        assertEquals(MusicSourceUrlVerdict.OK, verdict("https://API.Example.com:443/x#frag"))
    }

    @Test
    fun plainHttpIsRefused() {
        assertEquals(MusicSourceUrlVerdict.NOT_HTTPS, verdict("http://api.example.com/search"))
        assertEquals(MusicSourceUrlVerdict.NOT_HTTPS, verdict("http://api.example.com:443/search"))
    }

    @Test
    fun otherSchemesAndJunkAreNotLinks() {
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("ftp://api.example.com/x"))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("file:///etc/passwd"))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("content://media/external/audio"))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("javascript:alert(1)"))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict(""))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("not a link"))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("https://api.example.com/\u0000x"))
        assertEquals(MusicSourceUrlVerdict.NOT_A_LINK, verdict("https://api.example.com/" + "a".repeat(3000)))
    }

    @Test
    fun ipAddressesAreRefusedEvenWhenDeclared() {
        val ips = listOf(
            "https://1.2.3.4/x", "https://127.0.0.1/x", "https://10.0.0.5/x", "https://192.168.1.1/x",
            "https://169.254.169.254/latest/meta-data", "https://[::1]/x", "https://[fe80::1]/x",
            "https://[2606:4700:4700::1111]/x", "https://[::ffff:127.0.0.1]/x",
            // numbers a resolver reads as an address
            "https://2130706433/x", "https://0x7f.0.0.1/x", "https://0x7f.0.0.0x1/x",
        )
        for (url in ips) {
            val host = url.removePrefix("https://").substringBefore('/')
            val declared = setOf(host.removePrefix("[").removeSuffix("]"), "2130706433", "0x7f.0.0.1", "0x7f.0.0.0x1")
            assertEquals(url, MusicSourceUrlVerdict.IP_LITERAL, verdict(url, declared))
        }
    }

    @Test
    fun namesThatOnlyMeanSomethingAtHomeAreRefused() {
        val names = listOf(
            "localhost", "api.localhost", "printer.local", "nas.lan", "db.internal", "box.home.arpa", "intranet",
            "wiki.corp", "router.home", "thing.localdomain", "x.invalid",
        )
        for (name in names) {
            assertEquals(name, MusicSourceUrlVerdict.PRIVATE_NAME, verdict("https://$name/x", setOf(name)))
        }
    }

    @Test
    fun aLoginInTheLinkIsRefused() {
        assertEquals(MusicSourceUrlVerdict.HAS_LOGIN, verdict("https://user:pass@api.example.com/x"))
        assertEquals(MusicSourceUrlVerdict.HAS_LOGIN, verdict("https://token@api.example.com/x"))
        // the classic trick: the part before the @ looks like the allowed host, the real host is another
        assertEquals(MusicSourceUrlVerdict.HAS_LOGIN, verdict("https://api.example.com@evil.example.net/x"))
    }

    @Test
    fun anyPortButTheDefaultIsRefused() {
        assertEquals(MusicSourceUrlVerdict.ODD_PORT, verdict("https://api.example.com:8443/x"))
        assertEquals(MusicSourceUrlVerdict.ODD_PORT, verdict("https://api.example.com:80/x"))
    }

    @Test
    fun aHostThatWasNotDeclaredIsRefused() {
        assertEquals(MusicSourceUrlVerdict.NOT_DECLARED, verdict("https://evil.example.net/x"))
        // a subdomain of a declared host is another host
        assertEquals(MusicSourceUrlVerdict.NOT_DECLARED, verdict("https://sub.api.example.com/x"))
        assertEquals(MusicSourceUrlVerdict.NOT_DECLARED, verdict("https://api.example.com.evil.net/x"))
        assertEquals(MusicSourceUrlVerdict.NOT_DECLARED, verdict("https://example.com/x"))
        assertEquals(MusicSourceUrlVerdict.NOT_DECLARED, verdict("https://api.example.com/x", emptySet()))
    }

    @Test
    fun declaredHostsMustBeExactPublicNames() {
        assertEquals("api.example.com", MusicModuleHostRules.declaredHost("api.example.com"))
        assertEquals("api.example.com", MusicModuleHostRules.declaredHost("  API.Example.com "))
        val bad = listOf(
            "", "*.example.com", "example.com:443", "https://example.com", "example.com/path", "a b.example.com",
            "user@example.com", "example.com?x=1", "example.com#x", "localhost", "foo.local", "10.0.0.1", "[::1]",
            "0x7f.0.0.1", "2130706433", "example", "-bad.example.com", "bad-.example.com", "a..b.example.com",
            "ex_ample.com", "example.123",
        )
        for (name in bad) assertNull(name, MusicModuleHostRules.declaredHost(name))
    }

    @Test
    fun publicNamesAndNumbersAreTold() {
        assertTrue(MusicModuleHostRules.isPublicHostName("music.example.co.uk"))
        assertTrue(MusicModuleHostRules.isPublicHostName("xn--bcher-kva.example"))
        assertFalse(MusicModuleHostRules.isPublicHostName("example"))
        assertFalse(MusicModuleHostRules.isPublicHostName("a.b.c.4"))
        assertTrue(MusicModuleHostRules.isIpLiteral("1.2.3.4"))
        assertTrue(MusicModuleHostRules.isIpLiteral("::1"))
        assertTrue(MusicModuleHostRules.isIpLiteral("[2001:db8::1]"))
        assertFalse(MusicModuleHostRules.isIpLiteral("example.com"))
        assertFalse(MusicModuleHostRules.isIpLiteral("1.example.com"))
    }

    private fun blocked(text: String) = MusicModuleHostRules.isBlockedAddress(InetAddress.getByName(text))

    @Test
    fun privateAndLocalAddressesAreBlockedWhateverNameLedThere() {
        val blockedOnes = listOf(
            "0.0.0.0", "127.0.0.1", "127.1.2.3", "10.0.0.1", "10.255.255.255", "172.16.0.1", "172.31.255.255",
            "192.168.0.1", "169.254.169.254", "100.64.0.1", "100.127.255.255", "224.0.0.1", "255.255.255.255",
            "192.0.2.1", "198.18.0.1", "198.51.100.7", "203.0.113.9",
            "::1", "::", "fe80::1", "fc00::1", "fd7a:115c:a1e0::1", "::ffff:10.0.0.1", "::ffff:127.0.0.1",
            "64:ff9b::7f00:1", "2002:7f00:1::1", "2001:db8::1", "ff02::1",
        )
        for (address in blockedOnes) assertTrue(address, blocked(address))
    }

    @Test
    fun publicAddressesAreNotBlocked() {
        for (address in listOf("8.8.8.8", "1.1.1.1", "172.15.0.1", "172.32.0.1", "100.63.255.255", "100.128.0.1", "2606:4700:4700::1111")) {
            assertFalse(address, blocked(address))
        }
    }
}
