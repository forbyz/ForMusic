package com.zukatune.app.data.innertube

import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.ReleaseType
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeParsersTest {

    @Test
    fun `parses WEB_REMIX search song results defensively`() {
        val sampleJson = """
            {
              "responseContext": { "visitorData": "CgtSampleVisitorData" },
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": { "videoId": "E7kHvjvU6JY" },
                                  "flexColumns": [
                                    {
                                      "musicResponsiveListItemFlexColumnRenderer": {
                                        "text": { "runs": [{ "text": "Hati-Hati di Jalan" }] }
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemFlexColumnRenderer": {
                                        "text": {
                                          "runs": [
                                            { "text": "Tulus" },
                                            { "text": " • " },
                                            { "text": "Manusia" },
                                            { "text": " • " },
                                            { "text": "4:02" }
                                          ]
                                        }
                                      }
                                    }
                                  ],
                                  "thumbnail": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": {
                                        "thumbnails": [
                                          { "url": "https://yt3.googleusercontent.com/sample=w120-h120-l90-rj" }
                                        ]
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val root = NetworkClient.json.parseToJsonElement(sampleJson).jsonObject
        assertEquals("CgtSampleVisitorData", InnerTubeParsers.extractVisitorData(root))

        val songs = InnerTubeParsers.parseSearchSongs(root)
        assertEquals(1, songs.size)
        val song = songs[0]
        assertEquals("E7kHvjvU6JY", song.videoId)
        assertEquals("Hati-Hati di Jalan", song.title)
        assertEquals("Tulus", song.artist)
        assertEquals("Manusia", song.album)
        assertEquals(242, song.durationSeconds)
        assertEquals(
            "https://yt3.googleusercontent.com/sample=w512-h512-l90-rj",
            song.thumbnailForSize(512)
        )
    }

    @Test
    fun `extracts artistBrowseId and multi-artist collaborations without corrupting album field`() {
        val collabJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "vidCollab1" },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Membasuh" }] } } },
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [
                                              { "text": "Song" },
                                              { "text": " • " },
                                              {
                                                "text": "Hindia",
                                                "navigationEndpoint": {
                                                  "browseEndpoint": {
                                                    "browseId": "UC_HINDIA_1",
                                                    "browseEndpointContextSupportedConfigs": {
                                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                                    }
                                                  }
                                                }
                                              },
                                              { "text": " & " },
                                              {
                                                "text": "Rara Sekar",
                                                "navigationEndpoint": {
                                                  "browseEndpoint": {
                                                    "browseId": "UC_RARA_2",
                                                    "browseEndpointContextSupportedConfigs": {
                                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                                    }
                                                  }
                                                }
                                              },
                                              { "text": " • " },
                                              {
                                                "text": "Menari Dengan Bayangan",
                                                "navigationEndpoint": {
                                                  "browseEndpoint": {
                                                    "browseId": "MPREb_ALBUM1",
                                                    "browseEndpointContextSupportedConfigs": {
                                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                                    }
                                                  }
                                                }
                                              },
                                              { "text": " • " },
                                              { "text": "6:14" }
                                            ]
                                          }
                                        }
                                      }
                                    ]
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "vidCollab2" },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "STAY" }] } } },
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [
                                              { "text": "The Kid LAROI", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_LAROI" } } },
                                              { "text": " & " },
                                              { "text": "Justin Bieber", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_BIEBER" } } },
                                              { "text": " • " },
                                              { "text": "2:21" }
                                            ]
                                          }
                                        }
                                      }
                                    ]
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val root = NetworkClient.json.parseToJsonElement(collabJson).jsonObject
        val songs = InnerTubeParsers.parseSearchSongs(root)
        assertEquals(2, songs.size)

        val s1 = songs[0]
        assertEquals("UC_HINDIA_1", s1.artistBrowseId)
        assertEquals("Hindia & Rara Sekar", s1.artist)
        assertEquals("Menari Dengan Bayangan", s1.album)
        assertEquals(2, s1.artists.size)
        assertEquals("UC_HINDIA_1", s1.artists[0].browseId)
        assertEquals("UC_RARA_2", s1.artists[1].browseId)
        assertEquals(374, s1.durationSeconds)

        val s2 = songs[1]
        assertEquals("UC_LAROI", s2.artistBrowseId)
        assertEquals("", s2.album)
        assertEquals(2, s2.artists.size)
        assertEquals(141, s2.durationSeconds)
    }

    @Test
    fun `parses next queue, continuationToken, automixPlaylistId, relatedBrowseId, and continuation response`() {
        val nextJson = """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [
                        {
                          "tabRenderer": {
                            "title": "Up next",
                            "content": {
                              "musicQueueRenderer": {
                                "content": {
                                  "playlistPanelRenderer": {
                                    "contents": [
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "fHI8X4OXluQ",
                                          "title": { "runs": [{ "text": "Blinding Lights" }] },
                                          "longBylineText": {
                                            "runs": [
                                              {
                                                "text": "The Weeknd",
                                                "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_WEEKND" } }
                                              },
                                              { "text": " • " },
                                              { "text": "After Hours", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_AH" } } },
                                              { "text": " • " },
                                              { "text": "2020" },
                                              { "text": " • " },
                                              { "text": "886M views" }
                                            ]
                                          },
                                          "lengthText": { "runs": [{ "text": "3:24" }] },
                                          "thumbnail": {
                                            "thumbnails": [{ "url": "https://i.ytimg.com/vi/fHI8X4OXluQ/hqdefault.jpg" }]
                                          }
                                        }
                                      },
                                      {
                                        "automixPreviewVideoRenderer": {
                                          "content": {
                                            "automixPlaylistVideoRenderer": {
                                              "navigationEndpoint": {
                                                "watchPlaylistEndpoint": { "playlistId": "RDAMVM_AUTOMIX_1" }
                                              }
                                            }
                                          }
                                        }
                                      }
                                    ],
                                    "continuations": [
                                      { "nextRadioContinuationData": { "continuation": "CONT_TOKEN_ABC" } }
                                    ]
                                  }
                                }
                              }
                            }
                          }
                        },
                        {
                          "tabRenderer": {
                            "title": "Lyrics",
                            "endpoint": {
                              "browseEndpoint": { "browseId": "MPLYt_ITdMMXjqfGv" }
                            }
                          }
                        },
                        {
                          "tabRenderer": {
                            "title": "Related",
                            "endpoint": {
                              "browseEndpoint": { "browseId": "MPTRt_RELATED_99" }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val root = NetworkClient.json.parseToJsonElement(nextJson).jsonObject
        val result = InnerTubeParsers.parseNextResult(root)
        assertEquals("MPLYt_ITdMMXjqfGv", result.lyricsBrowseId)
        assertEquals("MPTRt_RELATED_99", result.relatedBrowseId)
        assertEquals("CONT_TOKEN_ABC", result.continuationToken)
        assertEquals("RDAMVM_AUTOMIX_1", result.automixPlaylistId)
        assertEquals(1, result.songs.size)
        assertEquals("UC_WEEKND", result.songs[0].artistBrowseId)
        assertEquals("After Hours", result.songs[0].album)
        assertEquals(204, result.songs[0].durationSeconds)

        // Continuation response
        val contJson = """
            {
              "continuationContents": {
                "playlistPanelContinuation": {
                  "contents": [{
                    "playlistPanelVideoRenderer": {
                      "videoId": "contVid1",
                      "title": { "runs": [{ "text": "Starboy" }] },
                      "longBylineText": { "runs": [{ "text": "The Weeknd" }] },
                      "lengthText": { "runs": [{ "text": "3:50" }] }
                    }
                  }],
                  "continuations": [
                    { "nextRadioContinuationData": { "continuation": "CONT_TOKEN_NEXT" } }
                  ]
                }
              }
            }
        """.trimIndent()
        val contResult = InnerTubeParsers.parseNextResult(NetworkClient.json.parseToJsonElement(contJson).jsonObject)
        assertEquals(1, contResult.songs.size)
        assertEquals("contVid1", contResult.songs[0].videoId)
        assertEquals("CONT_TOKEN_NEXT", contResult.continuationToken)
    }

    @Test
    fun `parses Related MPTRt browse response into songs, similarArtists, and playlistTitles`() {
        val relatedJson = """
            {
              "contents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "musicCarouselShelfRenderer": {
                        "contents": [
                          {
                            "musicTwoRowItemRenderer": {
                              "title": { "runs": [{ "text": "Hindia" }] },
                              "subtitle": { "runs": [{ "text": "1.5M subscribers" }] },
                              "navigationEndpoint": {
                                "browseEndpoint": {
                                  "browseId": "UC_HINDIA",
                                  "browseEndpointContextSupportedConfigs": {
                                    "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                  }
                                }
                              }
                            }
                          },
                          {
                            "musicTwoRowItemRenderer": {
                              "title": { "runs": [{ "text": "Indie Indonesia Hits" }] },
                              "subtitle": { "runs": [{ "text": "Playlist" }] },
                              "navigationEndpoint": {
                                "browseEndpoint": {
                                  "browseId": "VLPL_INDO_INDIE",
                                  "browseEndpointContextSupportedConfigs": {
                                    "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                  }
                                }
                              }
                            }
                          },
                          {
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": { "videoId": "relSong1" },
                              "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Evaluasi" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Hindia" }] } } }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val rel = InnerTubeParsers.parseRelatedContext(NetworkClient.json.parseToJsonElement(relatedJson).jsonObject)
        assertEquals(1, rel.similarArtists.size)
        assertEquals("UC_HINDIA", rel.similarArtists[0].browseId)
        assertEquals(listOf("Indie Indonesia Hits"), rel.playlistTitles)
        assertEquals(1, rel.playlists.size)
        assertEquals("Indie Indonesia Hits", rel.playlists[0].title)
        assertEquals("VLPL_INDO_INDIE", rel.playlists[0].browseId)
        assertEquals(1, rel.songs.size)
        assertEquals("relSong1", rel.songs[0].videoId)
    }

    @Test
    fun `parses ArtistPage with musicImmersiveHeaderRenderer and musicVisualHeaderRenderer and searchArtists`() {
        val immersiveArtistJson = """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [{ "text": "Tulus" }] },
                  "description": { "runs": [{ "text": "Penyanyi & penulis lagu Indonesia" }] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscriberCountText": { "runs": [{ "text": "3.2M subscribers" }] }
                    }
                  },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": { "thumbnails": [{ "url": "https://yt3.ggpht.com/tulus=w544" }] }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Songs" }] },
                                "contents": [{
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "E7kHvjvU6JY" },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Hati-Hati di Jalan" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Tulus" }, { "text": " • " }, { "text": "Manusia" }] } } }
                                    ]
                                  }
                                }]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Albums" }] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Manusia" }] },
                                    "subtitle": { "runs": [{ "text": "Album • 2022" }] },
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_MANUSIA" } }
                                  }
                                }]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Singles & EPs" }] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Nala" }] },
                                    "subtitle": { "runs": [{ "text": "Single • 2022" }] },
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_NALA" } }
                                  }
                                }]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{ "text": "Fans might also like" }] } } },
                                "contents": [{
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Yura Yunita" }] },
                                    "subtitle": { "runs": [{ "text": "1.1M subscribers" }] },
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_YURA" } }
                                  }
                                }]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val page1 = InnerTubeParsers.parseArtistPage(
            NetworkClient.json.parseToJsonElement(immersiveArtistJson).jsonObject,
            fallbackBrowseId = "UC_TULUS"
        )
        assertEquals("Tulus", page1.name)
        assertEquals("3.2M subscribers", page1.subscribers)
        assertEquals(1, page1.topSongs.size)
        assertEquals(1, page1.albums.size)
        assertEquals("MPREb_MANUSIA", page1.albums[0].browseId)
        assertEquals(1, page1.singles.size)
        assertEquals("MPREb_NALA", page1.singles[0].browseId)
        assertEquals(1, page1.relatedArtists.size)
        assertEquals("UC_YURA", page1.relatedArtists[0].browseId)

        val visualArtistJson = """
            {
              "header": {
                "musicVisualHeaderRenderer": {
                  "title": { "runs": [{ "text": "YOASOBI" }] },
                  "foregroundThumbnail": {
                    "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [{ "url": "https://yt3.ggpht.com/yoasobi=w544" }] } }
                  }
                }
              },
              "contents": {}
            }
        """.trimIndent()
        val page2 = InnerTubeParsers.parseArtistPage(NetworkClient.json.parseToJsonElement(visualArtistJson).jsonObject)
        assertEquals("YOASOBI", page2.name)
        assertEquals("https://yt3.ggpht.com/yoasobi=w544", page2.thumbnailUrl)

        val searchArtistJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "navigationEndpoint": {
                                    "browseEndpoint": {
                                      "browseId": "UC_TULUS",
                                      "browseEndpointContextSupportedConfigs": {
                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                      }
                                    }
                                  },
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Tulus" }] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist • 10M monthly listeners" }] } } }
                                  ]
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val artistSearch = InnerTubeParsers.parseSearchArtists(NetworkClient.json.parseToJsonElement(searchArtistJson).jsonObject)
        assertEquals(1, artistSearch.size)
        assertEquals("UC_TULUS", artistSearch[0].browseId)
        assertTrue(artistSearch[0].subtitle.contains("Artist"))
    }

    @Test
    fun `parses YouTube Music browse lyrics response`() {
        val lyricsJson = """
            {
              "contents": {
                "sectionListRenderer": {
                  "contents": [{
                    "musicDescriptionShelfRenderer": {
                      "description": { "runs": [{ "text": "Yeah\nI've been tryna call" }] },
                      "footer": { "runs": [{ "text": "Source: Musixmatch" }] }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val root = NetworkClient.json.parseToJsonElement(lyricsJson).jsonObject
        val parsed = InnerTubeParsers.parseYouTubeLyrics(root)
        assertNotNull(parsed)
        assertEquals("Yeah\nI've been tryna call", parsed?.first)
        assertEquals("Source: Musixmatch", parsed?.second)
    }

    @Test
    fun `parses account_menu activeAccountHeaderRenderer profile`() {
        val menuJson = """
            {
              "actions": [{
                "openPopupAction": {
                  "popup": {
                    "multiPageMenuRenderer": {
                      "header": {
                        "activeAccountHeaderRenderer": {
                          "accountName": { "runs": [{ "text": "Budi Santoso" }] },
                          "accountEmail": { "runs": [{ "text": "budi@example.com" }] },
                          "channelHandle": { "runs": [{ "text": "@budimusic" }] },
                          "accountPhoto": {
                            "thumbnails": [{ "url": "https://yt3.ggpht.com/avatar=s88" }]
                          }
                        }
                      }
                    }
                  }
                }
              }]
            }
        """.trimIndent()

        val root = NetworkClient.json.parseToJsonElement(menuJson).jsonObject
        val account = InnerTubeParsers.parseAccountInfo(root)
        assertNotNull(account)
        assertEquals("Budi Santoso", account?.name)
        assertEquals("budi@example.com", account?.email)
        assertEquals("@budimusic", account?.handle)
        assertEquals("https://yt3.ggpht.com/avatar=s88", account?.avatarUrl)
    }

    @Test
    fun `parses YouTube Music library playlists and twoColumn playlist tracks`() {
        val libraryJson = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "gridRenderer": {
                              "items": [{
                                "musicTwoRowItemRenderer": {
                                  "title": { "runs": [{ "text": "Chill Indo" }] },
                                  "subtitle": { "runs": [{ "text": "Playlist • 24 songs" }] },
                                  "navigationEndpoint": {
                                    "browseEndpoint": { "browseId": "VLPL123456" }
                                  },
                                  "thumbnailRenderer": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": { "thumbnails": [{ "url": "https://yt3.ggpht.com/pl=w226" }] }
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val libRoot = NetworkClient.json.parseToJsonElement(libraryJson).jsonObject
        val playlists = InnerTubeParsers.parseLibraryPlaylists(libRoot)
        assertEquals(1, playlists.size)
        assertEquals("VLPL123456", playlists[0].browseId)
        assertEquals("Chill Indo", playlists[0].title)

        val playlistTracksJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicPlaylistShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": { "videoId": "fHI8X4OXluQ" },
                              "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Blinding Lights" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "The Weeknd" }] } } }
                              ],
                              "fixedColumns": [
                                { "musicResponsiveListItemFixedColumnRenderer": { "text": { "runs": [{ "text": "3:20" }] } } }
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val tracksRoot = NetworkClient.json.parseToJsonElement(playlistTracksJson).jsonObject
        val songs = InnerTubeParsers.parsePlaylistSongs(tracksRoot)
        assertEquals(1, songs.size)
        assertEquals("fHI8X4OXluQ", songs[0].videoId)
        assertEquals("Blinding Lights", songs[0].title)
        assertEquals(200, songs[0].durationSeconds)
    }

    @Test
    fun `parses playbackTracking URLs and videoDetails lengthSeconds`() {
        val playerJson = """
            {
              "videoDetails": {
                "videoId": "E7kHvjvU6JY",
                "lengthSeconds": "242"
              },
              "playbackTracking": {
                "videostatsPlaybackUrl": {
                  "baseUrl": "//s.youtube.com/api/stats/playback?cl=123&docid=E7kHvjvU6JY"
                },
                "videostatsWatchtimeUrl": {
                  "baseUrl": "http://s.youtube.com/api/stats/watchtime?cl=123&docid=E7kHvjvU6JY"
                }
              }
            }
        """.trimIndent()

        val tracking = InnerTubeParsers.parsePlaybackTracking(
            NetworkClient.json.parseToJsonElement(playerJson).jsonObject
        )
        assertNotNull(tracking)
        assertEquals(
            "https://s.youtube.com/api/stats/playback?cl=123&docid=E7kHvjvU6JY",
            tracking!!.videostatsPlaybackUrl
        )
        assertEquals(
            "https://s.youtube.com/api/stats/watchtime?cl=123&docid=E7kHvjvU6JY",
            tracking.videostatsWatchtimeUrl
        )
        assertEquals(242, tracking.lengthSeconds)

        val emptyTrackingJson = """{ "videoDetails": { "videoId": "abc" } }"""
        assertEquals(
            null,
            InnerTubeParsers.parsePlaybackTracking(NetworkClient.json.parseToJsonElement(emptyTrackingJson).jsonObject)
        )
    }

    @Test
    fun `parses FEmusic_history shelves preserving recent order, deduplicating, and using flexColumns fallback`() {
        val historyJson = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Today" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "flexColumns": [
                                        {
                                          "musicResponsiveListItemFlexColumnRenderer": {
                                            "text": {
                                              "runs": [{
                                                "text": "Idol",
                                                "navigationEndpoint": { "watchEndpoint": { "videoId": "ZRtdQ81jPUQ" } }
                                              }]
                                            }
                                          }
                                        },
                                        {
                                          "musicResponsiveListItemFlexColumnRenderer": {
                                            "text": { "runs": [{ "text": "YOASOBI" }, { "text": " • " }, { "text": "3:33" }] }
                                          }
                                        }
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "E7kHvjvU6JY" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Hati-Hati di Jalan" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Tulus" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Yesterday" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "E7kHvjvU6JY" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Hati-Hati di Jalan" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Tulus" }] } } }
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "fHI8X4OXluQ" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Blinding Lights" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "The Weeknd" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val songs = InnerTubeParsers.parseHistorySongs(
            NetworkClient.json.parseToJsonElement(historyJson).jsonObject
        )
        assertEquals(listOf("ZRtdQ81jPUQ", "E7kHvjvU6JY", "fHI8X4OXluQ"), songs.map { it.videoId })
        assertEquals("YOASOBI", songs[0].artist)
        assertEquals(213, songs[0].durationSeconds)
    }

    @Test
    fun `parseUnifiedSearch parses Top Result artist, nested items, and categorized shelves with deduplication`() {
        val unifiedJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicCardShelfRenderer": {
                                "title": {
                                  "runs": [{
                                    "text": "YOASOBI",
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "UC_YOASOBI",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                        }
                                      }
                                    }
                                  }]
                                },
                                "subtitle": { "runs": [{ "text": "Artist" }, { "text": " • " }, { "text": "7.2M subscribers" }] },
                                "thumbnail": {
                                  "musicThumbnailRenderer": {
                                    "thumbnail": { "thumbnails": [{ "url": "https://yt3.ggpht.com/yoasobi=w226" }] }
                                  }
                                },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "ZRtdQ81jPUQ" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Idol" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Song" }, { "text": " • " }, { "text": "YOASOBI" }, { "text": " • " }, { "text": "3:33" }] } } }
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_BOOK1",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "THE BOOK" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "EP" }, { "text": " • " }, { "text": "YOASOBI" }, { "text": " • " }, { "text": "2021" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Songs" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "ZRtdQ81jPUQ" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Idol" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "YOASOBI" }] } } }
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "x8VYWazR5mE" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Yoru ni Kakeru" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "YOASOBI" }, { "text": " • " }, { "text": "4:21" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Albums" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_BOOK3",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "THE BOOK 3" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album" }, { "text": " • " }, { "text": "YOASOBI", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_YOASOBI" } } }, { "text": " • " }, { "text": "2023" }] } } }
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPREb_BOOK1",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "THE BOOK" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "EP" }, { "text": " • " }, { "text": "2021" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Singles & EPs" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_IDOL_SGL" } },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Idol" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Single" }, { "text": " • " }, { "text": "YOASOBI" }, { "text": " • " }, { "text": "2023" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Artists" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "UC_YOASOBI",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "YOASOBI" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist" }] } } }
                                      ]
                                    }
                                  },
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "UC_AYASE",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Ayase" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{ "text": "Community playlists" }] },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "VLPL_COMMUNITY",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                          }
                                        }
                                      },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Best of YOASOBI" }] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Playlist" }] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val result = InnerTubeParsers.parseUnifiedSearch(
            NetworkClient.json.parseToJsonElement(unifiedJson).jsonObject
        )

        assertEquals(listOf("UC_YOASOBI", "UC_AYASE"), result.artists.map { it.browseId })
        assertEquals(listOf("ZRtdQ81jPUQ", "x8VYWazR5mE"), result.songs.map { it.videoId })
        assertEquals(listOf("MPREb_BOOK3"), result.albums.map { it.browseId })
        assertEquals(ReleaseType.ALBUM, result.albums[0].releaseType)
        assertEquals("YOASOBI", result.albums[0].artistName)
        assertEquals("2023", result.albums[0].yearOrType)

        assertEquals(listOf("MPREb_BOOK1", "MPREb_IDOL_SGL"), result.singlesAndEps.map { it.browseId })
        assertEquals(ReleaseType.EP, result.singlesAndEps[0].releaseType)
        assertEquals(ReleaseType.SINGLE, result.singlesAndEps[1].releaseType)
    }

    @Test
    fun `parseUnifiedSearch parses Top Result album EP and Top Result song cards`() {
        val topAlbumJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicCardShelfRenderer": {
                              "title": {
                                "runs": [{
                                  "text": "Menari Dengan Bayangan",
                                  "navigationEndpoint": {
                                    "browseEndpoint": {
                                      "browseId": "MPREb_MDB",
                                      "browseEndpointContextSupportedConfigs": {
                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                      }
                                    }
                                  }
                                }]
                              },
                              "subtitle": {
                                "runs": [
                                  { "text": "Album" },
                                  { "text": " • " },
                                  { "text": "Hindia", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_HINDIA" } } },
                                  { "text": " • " },
                                  { "text": "2019" }
                                ]
                              },
                              "thumbnail": {
                                "musicThumbnailRenderer": {
                                  "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/mdb=w544" }] }
                                }
                              }
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val albumTop = InnerTubeParsers.parseUnifiedSearch(
            NetworkClient.json.parseToJsonElement(topAlbumJson).jsonObject
        )
        assertEquals(1, albumTop.albums.size)
        assertEquals("MPREb_MDB", albumTop.albums[0].browseId)
        assertEquals("Hindia", albumTop.albums[0].artistName)
        assertEquals("2019", albumTop.albums[0].yearOrType)
        assertEquals(ReleaseType.ALBUM, albumTop.albums[0].releaseType)

        val topSongJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicCardShelfRenderer": {
                              "title": {
                                "runs": [{
                                  "text": "Hati-Hati di Jalan",
                                  "navigationEndpoint": { "watchEndpoint": { "videoId": "E7kHvjvU6JY" } }
                                }]
                              },
                              "subtitle": {
                                "runs": [
                                  { "text": "Song" },
                                  { "text": " • " },
                                  { "text": "Tulus", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_TULUS" } } },
                                  { "text": " • " },
                                  { "text": "Manusia", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_MANUSIA" } } },
                                  { "text": " • " },
                                  { "text": "4:02" }
                                ]
                              }
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val songTop = InnerTubeParsers.parseUnifiedSearch(
            NetworkClient.json.parseToJsonElement(topSongJson).jsonObject
        )
        assertEquals(1, songTop.songs.size)
        assertEquals("E7kHvjvU6JY", songTop.songs[0].videoId)
        assertEquals("Tulus", songTop.songs[0].artist)
        assertEquals("Manusia", songTop.songs[0].album)
        assertEquals(242, songTop.songs[0].durationSeconds)
    }

    @Test
    fun `detectReleaseType handles EP, Single, Album, artist named The Singles, and shelf fallback`() {
        assertEquals(
            ReleaseType.EP,
            InnerTubeParsers.detectReleaseType(
                runs = listOf(
                    InnerTubeParsers.ParsedRun("EP"),
                    InnerTubeParsers.ParsedRun(" • "),
                    InnerTubeParsers.ParsedRun("2024")
                ),
                subtitleText = "EP • 2024"
            )
        )
        assertEquals(
            ReleaseType.SINGLE,
            InnerTubeParsers.detectReleaseType(
                runs = listOf(
                    InnerTubeParsers.ParsedRun("Single"),
                    InnerTubeParsers.ParsedRun(" • "),
                    InnerTubeParsers.ParsedRun("2023")
                ),
                subtitleText = "Single • 2023"
            )
        )
        assertEquals(
            ReleaseType.ALBUM,
            InnerTubeParsers.detectReleaseType(
                runs = listOf(
                    InnerTubeParsers.ParsedRun("Album"),
                    InnerTubeParsers.ParsedRun(" • "),
                    InnerTubeParsers.ParsedRun("The Singles"),
                    InnerTubeParsers.ParsedRun(" • "),
                    InnerTubeParsers.ParsedRun("2020")
                ),
                subtitleText = "Album • The Singles • 2020"
            )
        )
        assertEquals(
            ReleaseType.ALBUM,
            InnerTubeParsers.detectReleaseType(
                runs = emptyList(),
                subtitleText = "Album • The Singles • 2020"
            )
        )
        assertEquals(
            ReleaseType.SINGLE,
            InnerTubeParsers.detectReleaseType(
                runs = listOf(InnerTubeParsers.ParsedRun("2022")),
                subtitleText = "2022",
                shelfTitle = "Singles & EPs"
            )
        )
    }

    @Test
    fun `parseSearchAlbums parses MPREb and OLAK releases, skips non-albums and duplicates`() {
        val albumsJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "title": { "runs": [{ "text": "Albums" }] },
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "MPREb_A1",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                        }
                                      }
                                    },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Manusia" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album" }, { "text": " • " }, { "text": "Tulus" }, { "text": " • " }, { "text": "2022" }] } } }
                                    ]
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "OLAK5uy_EP1" } },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Mini Demo" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "EP" }, { "text": " • " }, { "text": "2024" }] } } }
                                    ]
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_A1" } },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Manusia Duplicate" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Album" }] } } }
                                    ]
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "VLPL_IGNORE",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                        }
                                      }
                                    },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Not An Album" }] } } }
                                    ]
                                  }
                                },
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_BLANK_TITLE" } },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "   " }] } } }
                                    ]
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val albums = InnerTubeParsers.parseSearchAlbums(
            NetworkClient.json.parseToJsonElement(albumsJson).jsonObject
        )
        assertEquals(2, albums.size)
        assertEquals("MPREb_A1", albums[0].browseId)
        assertEquals(ReleaseType.ALBUM, albums[0].releaseType)
        assertEquals("Tulus", albums[0].artistName)
        assertEquals("2022", albums[0].yearOrType)

        assertEquals("OLAK5uy_EP1", albums[1].browseId)
        assertEquals(ReleaseType.EP, albums[1].releaseType)
        assertEquals("2024", albums[1].yearOrType)
    }

    @Test
    fun `parseUnifiedSearch inherits parent artist on nested card songs without artist run`() {
        val nestedSongJson = """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicCardShelfRenderer": {
                              "title": {
                                "runs": [{
                                  "text": "YOASOBI",
                                  "navigationEndpoint": {
                                    "browseEndpoint": {
                                      "browseId": "UCvpredjG93ifbCP1Y77JyFA",
                                      "browseEndpointContextSupportedConfigs": {
                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                      }
                                    }
                                  }
                                }]
                              },
                              "subtitle": { "runs": [{ "text": "Artist" }, { "text": " • " }, { "text": "36.8M monthly audience" }] },
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "flexColumns": [
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [{
                                              "text": "KILLA",
                                              "navigationEndpoint": { "watchEndpoint": { "videoId": "killa_vid_1" } }
                                            }]
                                          }
                                        }
                                      },
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [
                                              { "text": "Song" },
                                              { "text": " • " },
                                              { "text": "3:05" }
                                            ]
                                          }
                                        }
                                      }
                                    ]
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val result = InnerTubeParsers.parseUnifiedSearch(
            NetworkClient.json.parseToJsonElement(nestedSongJson).jsonObject
        )
        assertEquals(1, result.artists.size)
        assertEquals(1, result.songs.size)
        assertEquals("killa_vid_1", result.songs[0].videoId)
        assertEquals("YOASOBI", result.songs[0].artist)
        assertEquals("UCvpredjG93ifbCP1Y77JyFA", result.songs[0].artistBrowseId)
        assertEquals(185, result.songs[0].durationSeconds)
        assertEquals(listOf("YOASOBI"), result.songs[0].artists.map { it.name })
    }

    @Test
    fun `parseArtistPage parses monthlyAudience, views, and description shelf fallback`() {
        val headerDescJson = """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [{ "text": "YOASOBI" }] },
                  "description": { "runs": [{ "text": "Header biography text" }] },
                  "monthlyListenerCount": { "runs": [{ "text": "36.8M monthly audience" }] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscriberCountText": { "runs": [{ "text": "7.5M" }] }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicDescriptionShelfRenderer": {
                                "header": { "runs": [{ "text": "About" }] },
                                "subheader": { "runs": [{ "text": "7,250,343,502 views" }] },
                                "description": { "runs": [{ "text": "Shelf fallback biography text" }] }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val pageWithHeaderDesc = InnerTubeParsers.parseArtistPage(
            NetworkClient.json.parseToJsonElement(headerDescJson).jsonObject,
            fallbackBrowseId = "UCvpredjG93ifbCP1Y77JyFA"
        )
        assertEquals("36.8M monthly audience", pageWithHeaderDesc.monthlyAudience)
        assertEquals("7,250,343,502 views", pageWithHeaderDesc.views)
        assertEquals("Header biography text", pageWithHeaderDesc.description)

        val shelfFallbackJson = """
            {
              "header": {
                "musicVisualHeaderRenderer": {
                  "title": { "runs": [{ "text": "Artist Shelf" }] },
                  "monthlyListenerCount": { "runs": [{ "text": "1.2M monthly listeners" }] }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicDescriptionShelfRenderer": {
                                "subheader": { "runs": [{ "text": "12,345 views" }] },
                                "description": { "runs": [{ "text": "Shelf biography fallback" }] }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val pageWithShelfFallback = InnerTubeParsers.parseArtistPage(
            NetworkClient.json.parseToJsonElement(shelfFallbackJson).jsonObject
        )
        assertEquals("1.2M monthly listeners", pageWithShelfFallback.monthlyAudience)
        assertEquals("12,345 views", pageWithShelfFallback.views)
        assertEquals("Shelf biography fallback", pageWithShelfFallback.description)
    }
}
