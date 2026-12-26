package com.nuvio.tv.data.remote.api

import com.nuvio.tv.data.remote.dto.GitHubContributorDto
import com.nuvio.tv.data.remote.dto.GitHubReleaseDto
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

interface GitHubReleaseApi {

    /** Archi OS releases, by the repository's number: that stays the same when the repository is renamed. */
    @GET("repositories/1511286193/releases")
    suspend fun getArchiReleases(@Query("per_page") perPage: Int = 100): Response<List<GitHubReleaseDto>>

    /** The newest release in the same form, as a file on the release itself: without GitHub's limit of requests per hour. */
    @GET
    suspend fun getArchiReleaseFile(
        @Url url: String = "https://github.com/4rch00/Archi-OS/releases/latest/download/releases.json"
    ): Response<List<GitHubReleaseDto>>

    @GET("repositories/1511286193/releases/tags/{tag}")
    suspend fun getArchiReleaseByTag(@Path("tag") tag: String): Response<GitHubReleaseDto>

    @GET("repos/{owner}/{repo}/releases/latest")
    suspend fun getLatestRelease(
        @Path("owner") owner: String,
        @Path("repo") repo: String
    ): Response<GitHubReleaseDto>

    @GET("repos/{owner}/{repo}/releases/tags/{tag}")
    suspend fun getReleaseByTag(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("tag") tag: String
    ): Response<GitHubReleaseDto>

    @GET("repos/{owner}/{repo}/releases")
    suspend fun getReleases(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Query("per_page") perPage: Int = 100
    ): Response<List<GitHubReleaseDto>>

    @GET("repos/{owner}/{repo}/contributors")
    suspend fun getContributors(
        @Path("owner") owner: String,
        @Path("repo") repo: String
    ): Response<List<GitHubContributorDto>>
}
