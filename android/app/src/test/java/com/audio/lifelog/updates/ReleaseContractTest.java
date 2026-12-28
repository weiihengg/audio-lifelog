package com.audio.lifelog.updates;

import static org.junit.Assert.assertEquals;

import com.audio.lifelog.settings.UpdateChannel;

import org.junit.Test;

/** Pure JVM tests of the contract/endpoint seam; the field names come from one checked-in JSON. */
public class ReleaseContractTest {

    @Test
    public void contractReadsAllSixNamesFromTheCheckedInJson() {
        ReleaseContract contract = ReleaseContract.fromJson(ReleaseFixtures.CONTRACT);

        assertEquals("versionCode", contract.versionCodeField());
        assertEquals("apkSha256", contract.apkSha256Field());
        assertEquals("apkName", contract.apkNameField());
        assertEquals("version.json", contract.manifestFileName());
        assertEquals("releases/latest", contract.latestReleasePath());
        assertEquals("lifelog-release.apk", contract.apkAssetName());
    }

    @Test
    public void endpointTargetsTheLatestRelease() {
        ReleaseContract contract = ReleaseContract.fromJson(ReleaseFixtures.CONTRACT);
        ReleaseEndpoint endpoint = new ReleaseEndpoint(
                "https://api.github.com", "weiihengg/audio-lifelog", contract.latestReleasePath());

        assertEquals("https://api.github.com/repos/weiihengg/audio-lifelog/releases/latest",
                endpoint.releaseUrl());
    }

    @Test
    public void endpointForChannelTargetsLatestForStableAndListForBeta() {
        ReleaseContract contract = ReleaseContract.fromJson(ReleaseFixtures.CONTRACT);
        ReleaseEndpoint stable = ReleaseEndpoint.forChannel(
                "https://api.github.com", "weiihengg/audio-lifelog",
                contract.latestReleasePath(), UpdateChannel.STABLE);
        ReleaseEndpoint beta = ReleaseEndpoint.forChannel(
                "https://api.github.com", "weiihengg/audio-lifelog",
                contract.latestReleasePath(), UpdateChannel.BETA);

        assertEquals("https://api.github.com/repos/weiihengg/audio-lifelog/releases/latest",
                stable.releaseUrl());
        assertEquals("https://api.github.com/repos/weiihengg/audio-lifelog/releases?per_page=50",
                beta.releaseUrl());
    }

    @Test(expected = IllegalArgumentException.class)
    public void malformedContractIsRejectedRatherThanDefaulted() {
        ReleaseContract.fromJson("{\"versionCodeField\":\"\"}");
    }
}
