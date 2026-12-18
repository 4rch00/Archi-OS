package com.nuvio.app.youtube

import com.nuvio.app.youtube.account.YouTubeAccountFeedParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies the TVHTML5 topic-feed shapes (Live/Music/Gaming/News/Sports) reach the shared model. */
class TvTopicFeedParserTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parse(text: String) =
        YouTubeAccountFeedParser.parse(json.parseToJsonElement(text) as JsonObject)

    @Test
    fun `tv topic page parses its shelves and root continuation`() {
        val feed = parse(TV_PAGE)
        assertEquals(1, feed.shelves.size)
        val shelf = feed.shelves.first()
        assertEquals("Trending live", shelf.title)
        assertEquals(1, shelf.videos.size)
        val video = shelf.videos.first()
        assertEquals("abc12345678", video.videoId)
        assertEquals("Test live tile", video.title)
        assertEquals("1:23", video.durationText)
        assertEquals("Test Channel", video.channelName)
        assertTrue(video.isLive)
        assertEquals("https://i.ytimg.com/vi/abc12345678/hq.jpg", video.thumbnailUrl)
        assertEquals("root-token", feed.continuation)
    }

    @Test
    fun `tv topic continuation page parses its tiles and next token`() {
        val feed = parse(TV_CONTINUATION)
        assertEquals(1, feed.shelves.size)
        val video = feed.shelves.first().videos.single()
        assertEquals("def12345678", video.videoId)
        assertEquals("More live tile", video.title)
        assertEquals("next-token", feed.continuation)
    }

    private companion object {
        private fun tile(contentId: String, title: String, duration: String = "1:23"): String = """
            {
              "tileRenderer": {
                "style": "TILE_STYLE_VIDEO",
                "contentType": "TILE_CONTENT_TYPE_VIDEO",
                "contentId": "$contentId",
                "header": {
                  "tileHeaderRenderer": {
                    "thumbnail": {
                      "thumbnails": [
                        { "url": "https://i.ytimg.com/vi/$contentId/hq.jpg", "width": 480, "height": 360 }
                      ]
                    },
                    "thumbnailOverlays": [
                      {
                        "thumbnailOverlayTimeStatusRenderer": {
                          "text": { "simpleText": "$duration" },
                          "style": "LIVE"
                        }
                      }
                    ]
                  }
                },
                "metadata": {
                  "tileMetadataRenderer": {
                    "title": { "simpleText": "$title" },
                    "lines": [
                      {
                        "lineRenderer": {
                          "items": [
                            {
                              "lineItemRenderer": {
                                "text": {
                                  "runs": [
                                    { "text": "Test Channel" },
                                    { "text": " \u00b7 " },
                                    { "text": "1M views" }
                                  ]
                                }
                              }
                            }
                          ]
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        private val TV_PAGE = """
            {
              "contents": {
                "tvBrowseRenderer": {
                  "content": {
                    "tvSurfaceContentRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "shelfRenderer": {
                                "title": { "simpleText": "Trending live" },
                                "content": {
                                  "horizontalListRenderer": {
                                    "items": [ ${tile("abc12345678", "Test live tile")} ],
                                    "continuations": [
                                      { "nextContinuationData": { "continuation": "shelf-token" } }
                                    ]
                                  }
                                }
                              }
                            }
                          ],
                          "continuations": [
                            { "nextContinuationData": { "continuation": "root-token" } }
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        private val TV_CONTINUATION = """
            {
              "continuationContents": {
                "sectionListContinuation": {
                  "contents": [
                    {
                      "shelfRenderer": {
                        "content": {
                          "horizontalListRenderer": {
                            "items": [ ${tile("def12345678", "More live tile")} ]
                          }
                        }
                      }
                    }
                  ],
                  "continuations": [
                    { "nextContinuationData": { "continuation": "next-token" } }
                  ]
                }
              }
            }
        """.trimIndent()
    }
}
