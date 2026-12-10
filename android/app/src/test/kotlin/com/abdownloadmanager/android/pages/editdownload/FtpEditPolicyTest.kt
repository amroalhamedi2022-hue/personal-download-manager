package com.abdownloadmanager.android.pages.editdownload

import ir.amirab.downloader.ftp.FtpDownloadItem
import ir.amirab.downloader.ftp.FtpEditPolicy
import org.junit.Assert.*
import org.junit.Test

class FtpEditPolicyTest {
    @Test fun mixedCaseSchemeAndEquivalentPathAreNotInvalid() {
        assertTrue(FtpEditPolicy.sameFile("Ftp://172.16.0.85:3721/download/HyperGet.apk",
            "ftp://172.16.0.85:3721/download/HyperGet.apk"))
        assertTrue(FtpEditPolicy.sameFile("ftp://example.org/file [1].zip","ftp://example.org:21/file%20%5B1%5D.zip"))
    }
    @Test fun neverMixDifferentEndpointsAccountsOrDestinations() {
        val item = FtpDownloadItem(id=1,folder="/downloads",name="a.zip",
            link="ftp://example.org:3721/a.zip",startTime=1)
        assertTrue(FtpEditPolicy.requiresRetainedIdentity(item))
        assertTrue(FtpEditPolicy.retainsIdentity(item,item.copy(link="FTP://example.org:3721/a.zip")))
        assertFalse(FtpEditPolicy.retainsIdentity(item,item.copy(link="ftp://example.org:3722/a.zip")))
        assertFalse(FtpEditPolicy.retainsIdentity(item,item.copy(link="ftp://example.org:3721/b.zip")))
        assertFalse(FtpEditPolicy.retainsIdentity(item,item.copy(username="other")))
        assertFalse(FtpEditPolicy.retainsIdentity(item,item.copy(name="new.zip")))
        assertFalse(FtpEditPolicy.sameFile(item.link,"https://example.org/a.zip"))
    }
}
