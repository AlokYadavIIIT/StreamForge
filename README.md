StreamForge
StreamForge is a Java Spring Boot backend for video upload, automatic media
processing and HTTP Live Streaming (HLS). It uses PostgreSQL for video metadata
and processing state, FFmpeg for transcoding and thumbnails, and FFprobe for
media inspection.
Features
- MP4 upload validation and video metadata persistence.
- Video CRUD APIs with pagination and sorting.
- Automatic background processing using Spring Scheduler and database polling.
- FFprobe extraction of duration, resolution and video codec.
- Adaptive HLS video-on-demand (VOD) with H.264 video and AAC audio, when audio exists.
- 360p, 480p, 720p and 1080p renditions, selected according to the source resolution.
- Aspect-ratio preservation and avoidance of unnecessary upscaling.
- Six-second target segment duration and aligned rendition segment boundaries.
- HLS master and rendition playlists, with resolution-specific segment delivery.
- FFmpeg thumbnail generation and thumbnail delivery API.
- Lease-based processing, heartbeats, retries and expired-lease recovery.
- Attempt-specific output isolation and scheduled abandoned-output cleanup.
- Configurable processing timeouts, diagnostic logs and output validation.
  Prerequisites
- Java 21
- Maven Wrapper (included in the repository)
- PostgreSQL
- FFmpeg with libx264, AAC, MJPEG and HLS support
- FFprobe
  Download FFmpeg from https://ffmpeg.org/download.html.

On Windows, add the FFmpeg bin directory to PATH, restart PowerShell and the IDE,
and verify:
where.exe ffmpeg
where.exe ffprobe
ffmpeg -version
ffprobe -version

ffmpeg -hide_banner -encoders | Select-String "libx264"
ffmpeg -hide_banner -encoders | Select-String " aac "
ffmpeg -hide_banner -encoders | Select-String "mjpeg"
ffmpeg -hide_banner -muxers | Select-String "hls"
Database setup
Create the development database and configure a PostgreSQL user with the
permissions necessary for the application. Apply the schema scripts in order:
1. db/schema/001_create_videos.sql
2. db/schema/002_add_video_metadata.sql
3. db/schema/003_add_processing_recovery.sql
4. db/schema/004_add_video_thumbnail.sql
   Apply each migration once to the intended database. For an existing database,
   apply only migrations that have not already been applied. The scripts are not
   assumed to be idempotent.

The thumbnail migration adds nullable thumbnail_key metadata and a database
constraint that associates a published thumbnail with its published HLS output.
The earlier migrations add media metadata and processing recovery information.
Application configuration
Configuration is defined in src/main/resources/application.properties.
Database and storage
Setting	Default / value
DB_URL	jdbc:postgresql://localhost:5432/streamforge
DB_USERNAME	Required
DB_PASSWORD	Required
app.storage.location	./uploads
app.hls.location	./processed
Use environment variables for credentials. Never commit credentials or actual
uploaded/processed media to Git.
Media processing
Environment variable	Default
FFMPEG_PATH	ffmpeg
FFMPEG_TIMEOUT_SECONDS	300 seconds
FFPROBE_PATH	ffprobe
FFPROBE_TIMEOUT_SECONDS	30 seconds
AUTO_PROCESSING_ENABLED	false
PROCESSING_POLL_DELAY_MS	2000 ms
THUMBNAIL_TIMEOUT_SECONDS	30 seconds
Adaptive HLS video bitrates
These are configured target video bitrates, not measured total stream bandwidth.
Rendition	Environment variable	Default (kbps)
360p	HLS_BITRATE_360P	800
480p	HLS_BITRATE_480P	1400
720p	HLS_BITRATE_720P	2800
1080p	HLS_BITRATE_1080P	5000
For example:
$env:HLS_BITRATE_720P = "2800"
$env:FFMPEG_TIMEOUT_SECONDS = "300"
Processing reliability and cleanup
Application property	Default
app.processing.lease-duration-seconds	300
app.processing.heartbeat-interval-ms	60000
app.processing.max-retries	3
app.processing.retry-delay-seconds	30
app.processing.max-retry-delay-seconds	900
app.processing.recovery-delay-ms	30000
app.processing.cleanup-enabled	true
app.processing.cleanup-dry-run	true
app.processing.cleanup-retention-hours	24
app.processing.cleanup-delay-ms	60000
Keep cleanup dry-run enabled until its candidates have been reviewed. Dry-run
reports eligible abandoned output without deleting it.
Running the application
Ensure PostgreSQL is running and all required migrations have been applied.
From the project root, configure the current PowerShell session:
$env:DB_URL = "jdbc:postgresql://localhost:5432/streamforge"
$env:DB_USERNAME = Read-Host "PostgreSQL username"
$securePassword = Read-Host "PostgreSQL password" -AsSecureString
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new("", $securePassword).Password

$env:AUTO_PROCESSING_ENABLED = "true"
.\mvnw.cmd spring-boot:run
The default API address is http://localhost:8080. Environment variables set in
one terminal may not be available in another terminal.
Video processing workflow
MP4 upload and validation
|
Original file storage + PostgreSQL metadata (UPLOADED)
|
Scheduler claims video and assigns a processing attempt (PROCESSING)
|
FFprobe extracts source metadata
|
FFmpeg generates adaptive HLS renditions
|
Validate playlists, segment references and output
|
Generate optional JPEG thumbnail
|
Validate processing ownership and atomically publish metadata (READY)
|
HLS playback and thumbnail delivery
Video lifecycle
- UPLOADING: Upload is in progress.
- UPLOADED: Video is waiting for processing or an eligible retry.
- PROCESSING: A worker owns the current processing attempt.
- READY: Published HLS output is available for playback.
- FAILED: Processing failed permanently or exhausted its retry budget.
  A recoverable failure may transition a video from PROCESSING back to UPLOADED
  with a scheduled retry time. Successful processing clears its active lease.
  Adaptive bitrate streaming
  The processing service selects renditions based on the source video, preserves
  the aspect ratio, and avoids producing unnecessarily upscaled renditions. A
  1280x720 source, for example, produces 360p, 480p and 720p rather than 1080p.
  Lower-resolution sources are supported without forcing an upscale to 360p.

FFmpeg generates H.264 video and AAC audio (when present), with six-second target
segments and aligned keyframe boundaries across renditions. The master playlist
contains relative variant playlist locations, rendition resolution and measured
bandwidth information. A compatible HLS player can use this information to
choose renditions based on playback conditions.
Example output structure
For a successfully processed 1080p video:
uploads/
{storageKey}

processed/
{videoId}/
{attemptId}/
index.m3u8
ffmpeg.log
thumbnail.jpg
thumbnail.log
360p/
index.m3u8
segment_000.ts
segment_001.ts
480p/
index.m3u8
segment_000.ts
segment_001.ts
720p/
index.m3u8
segment_000.ts
segment_001.ts
1080p/
index.m3u8
segment_000.ts
segment_001.ts
The storage_key in the database contains the actual uploaded-file key. The number of renditions and segments depends on the
source. Thumbnail files are optional. Diagnostic logs are internal files and
are not exposed through the streaming API.

Each processing attempt uses its own output directory. PostgreSQL stores the key
of the published master playlist. Delivery resolves files using that published
key rather than the current or most recently created attempt. Existing flat
HLS layouts remain supported.
Example master playlist
#EXTM3U
#EXT-X-VERSION:6
#EXT-X-STREAM-INF:BANDWIDTH=955542,AVERAGE-BANDWIDTH=937594,RESOLUTION=640x360
360p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=1604267,AVERAGE-BANDWIDTH=1584013,RESOLUTION=854x480
480p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=3020032,AVERAGE-BANDWIDTH=2972807,RESOLUTION=1280x720
720p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=5436459,AVERAGE-BANDWIDTH=5229910,RESOLUTION=1920x1080
1080p/index.m3u8
These values are from a manual 1080p test. Actual measured bandwidth and
resolution depend on each input video.
API overview
Method	Endpoint	Purpose
POST	/api/videos	Upload video and JSON metadata as multipart form data
GET	/api/videos	List videos with pagination and sorting
GET	/api/videos/{videoId}	Retrieve video metadata and processing status
DELETE	/api/videos/{videoId}	Delete video metadata and attempt original-file and thumbnail cleanup
GET	/api/videos/{videoId}/hls/index.m3u8	Master playlist (or legacy media playlist)
GET	/api/videos/{videoId}/hls/{rendition}/index.m3u8	Rendition media playlist
GET	/api/videos/{videoId}/hls/{rendition}/{segmentName}	Rendition MPEG-TS segment
GET	/api/videos/{videoId}/hls/{segmentName}	Legacy flat MPEG-TS segment
GET	/api/videos/{videoId}/thumbnail	Published JPEG thumbnail
HLS playlists are delivered as application/vnd.apple.mpegurl, MPEG-TS
segments as video/mp2t, and thumbnails as image/jpeg. Existing playback
URLs do not need to change for adaptive HLS.

Playback requires a READY video. Filename and rendition validation, path
containment checks and symbolic-link checks restrict access to permitted
published files.
Thumbnail generation and delivery
FFmpeg generates a JPEG frame, preserving its aspect ratio within a
320x320 bounding box. Generation uses a temporary output file and a separate
timeout. On successful completion, the thumbnail is published in the same
processing attempt as the HLS output.

The video response includes thumbnailUrl when a READY video has published
thumbnail metadata. Ordinary thumbnail generation failure does not prevent
successful HLS playback if cleanup is safe and processing ownership is still
valid. Interruption, ownership loss or unsafe incomplete output must not be
silently treated as success.

A missing thumbnail is represented by a null thumbnail key/URL; its endpoint
can return HTTP 404. Thumbnail and HLS publication use the same database
completion transaction.
Processing reliability and recovery
- Atomic claiming prevents multiple workers from claiming the same eligible
  video simultaneously.
- Each claim receives a unique attempt ID and an expiring lease.
- Heartbeats renew valid leases while processing remains active.
- Ownership is checked before completion and failure updates.
- Retryable failures are scheduled with exponential backoff; permanent failures
  and exhausted retries transition to FAILED.
- The recovery scheduler identifies expired processing leases and schedules
  eligible videos for new attempts.
- A stale worker cannot publish its output over a newer attempt.
- The processing timeout is independent of the lease duration. A heartbeat
  renews the lease but does not extend the configured FFmpeg execution timeout.
- Recovery restarts processing in a new attempt directory; it does not resume
  an FFmpeg job from a checkpoint.
  Output cleanup and video deletion
  Scheduled abandoned-attempt cleanup uses database ownership checks, retention
  rules and a restricted file/directory structure. It protects published output,
  active attempts, recently modified files and unrecognized directory structures.
  It also supports nested rendition directories and known thumbnail output files.

Video deletion locks and checks the video record, rejects deletion while
PROCESSING, and removes database metadata before attempting physical deletion of
the original upload and its published thumbnail. Filesystem cleanup failures
after commit are logged. Database rollback cannot restore physical files, which
is why file removal is performed after successful metadata deletion.

Full removal of published HLS directories after video deletion remains pending.
Manual verification (Windows)
Use a video that you own or have permission to process. A disposable synthetic
720p video can also be generated without an external media file:
$testVideo = Join-Path $env:TEMP "streamforge-test-$([guid]::NewGuid()).mp4"
ffmpeg -f lavfi -i "testsrc2=size=1280x720:rate=25" -t 8 -c:v libx264 -pix_fmt yuv420p -an "$testVideo"

$metadataFile = Join-Path $env:TEMP "streamforge-metadata.json"
[System.IO.File]::WriteAllText($metadataFile, '{"title":"Thumbnail Integration Test","description":"End-to-end verification"}')

$response = curl.exe --fail-with-body -sS -X POST "http://localhost:8080/api/videos" -F "metadata=<$metadataFile;type=application/json" -F "file=@$testVideo;type=video/mp4"
if ($LASTEXITCODE -ne 0) { throw "Upload failed" }
$videoId = ($response | ConvertFrom-Json).id

Invoke-RestMethod "http://localhost:8080/api/videos/$videoId"
Repeat the GET request until the video becomes READY or reports FAILED. Once
READY, inspect the master playlist and download the thumbnail:
curl.exe -f "http://localhost:8080/api/videos/$videoId/hls/index.m3u8"

$thumbnailFile = Join-Path $env:TEMP "streamforge-thumbnail-$videoId.jpg"
curl.exe -f -o "$thumbnailFile" "http://localhost:8080/api/videos/$videoId/thumbnail"
if ($LASTEXITCODE -eq 0) { Invoke-Item $thumbnailFile }
Open the master playlist URL as a network stream in VLC or a compatible HLS
player to check playback.
Observed manual results
- A 1920x1080 source generated four renditions: 360p, 480p, 720p and 1080p.
- An 8-second 1280x720 source generated three renditions: 360p, 480p and 720p.
- The 720p source became READY, published a master playlist and generated a
  7,603-byte JPEG thumbnail.
- Published HLS and thumbnail keys shared the same video and attempt IDs.
- The video response returned both playback and thumbnail URLs.
- Deleting the disposable 720p test video returned HTTP 204, and its thumbnail
  was confirmed removed from disk.
- Earlier single-rendition HLS playback was verified in VLC.
  These observations establish generation and publication of multiple renditions.
  Automatic quality switching under changing network conditions has not yet
  been independently verified.
  Automated testing
  Configure valid PostgreSQL credentials in the current terminal before running
  integration tests. Apply the database migrations, use a development/test
  database, and ensure FFmpeg and FFprobe are installed. Stop any separately
  running application instance using the same test database.

Windows PowerShell:
$env:AUTO_PROCESSING_ENABLED = "false"
$env:APP_PROCESSING_AUTO_ENABLED = "false"
.\mvnw.cmd clean test
Linux/macOS:
AUTO_PROCESSING_ENABLED=false APP_PROCESSING_AUTO_ENABLED=false ./mvnw clean test
Selected test commands (Windows)
.\mvnw.cmd "-Dtest=HlsRenditionSelectorTests,FFmpegVideoProcessingServiceTests,HlsProcessingIntegrationTests,HlsAdaptiveDeliveryTests,HlsServiceTests" test

.\mvnw.cmd "-Dtest=FFmpegThumbnailGenerationServiceTests,ThumbnailDeliveryTests,VideoThumbnailMapperTests,ThumbnailStorageCleanupTests,ThumbnailPublicationIntegrationTests" test

.\mvnw.cmd "-Dtest=VideoServiceTests,FFmpegInterruptionTests,VideoProcessingOrchestratorTests,VideoAttemptCleanupIntegrationTests" test
Coverage includes upload validation, source metadata extraction, successful
transcoding, low-resolution rendition selection, corrupt/missing input,
processing failures, timeouts and interruption, master/media playlist validation,
segment delivery, attempt isolation, thumbnail publication and API delivery,
transaction safety, lease expiry and abandoned-output cleanup.
Latest verified result (2027-01-02)
Command: .\mvnw.cmd clean test (Windows PowerShell)
Metric	Result
Total tests	232
Passed	230
Failures	0
Errors	0
Skipped	2
Execution time	42.358 seconds
BUILD SUCCESS

Both skipped tests concern symbolic links:
- HlsAdaptiveDeliveryTests: symbolic links unavailable on the test system.
- HlsServiceTests: Windows reported that the required symbolic-link creation
  privilege was not held by the test client.
  The skipped cases should be run on a system that permits symbolic-link creation.
  Known limitations and future work
- Local filesystem storage and database polling; no distributed message queue
  or shared object storage integration yet.
- Full deletion of published HLS output after video deletion is pending.
- Abandoned-output cleanup skips directories whose database records are missing.
- Failed post-commit file deletion is logged but not automatically retried by
  the deletion service.
- Crash recovery restarts an attempt instead of resuming from a video
  processing checkpoint.
- Adaptive switching under changing network conditions and broader coverage
  of rotated/non-square-pixel media still need validation.
- Authorization, production caching policies and CDN integration remain future
  work.
- Filesystem side effects are not part of PostgreSQL transactions.