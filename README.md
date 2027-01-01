## Video Processing Module

StreamForge uses FFmpeg to convert uploaded MP4 videos
into HTTP Live Streaming (HLS) compatible files.

### Features

- H.264 video encoding
- AAC audio encoding when audio is present
- Single-quality HLS video-on-demand output
- Six-second target segment duration
- FFmpeg execution using Java ProcessBuilder
- Configurable processing timeout
- FFmpeg diagnostic logging
- Exit code and playlist validation
- Custom video processing exceptions
- Cleanup of incomplete processing output

### Prerequisites

- Java 21
- Maven Wrapper
- FFmpeg with libx264, AAC and HLS support
- FFprobe for media inspection

Download FFmpeg:
https://ffmpeg.org/download.html

### Windows Setup

1. Install or extract FFmpeg.
2. Add the FFmpeg bin directory to the Windows PATH.
3. Restart PowerShell and your IDE.
4. Verify the installation.

```powershell
where.exe ffmpeg
where.exe ffprobe
ffmpeg -version
ffprobe -version
```

Verify required encoding and HLS support:

```powershell
ffmpeg -hide_banner -encoders | Select-String "libx264"
ffmpeg -hide_banner -encoders | Select-String " aac "
ffmpeg -hide_banner -muxers | Select-String "hls"
```

### Application Configuration

The following properties are available in
`src/main/resources/application.properties`:

```properties
app.processing.ffmpeg-path=${FFMPEG_PATH:ffmpeg}
app.processing.timeout-seconds=${FFMPEG_TIMEOUT_SECONDS:300}
```

| Property | Default |
|---|---|
| FFMPEG_PATH | ffmpeg |
| FFMPEG_TIMEOUT_SECONDS | 300 seconds |

Override the configuration in PowerShell if required:

```powershell
$env:FFMPEG_PATH = "C:\ffmpeg\bin\ffmpeg.exe"
$env:FFMPEG_TIMEOUT_SECONDS = "300"
```

### Processing Workflow

```text
Original MP4
    |
VideoProcessingService
    |
FFmpegVideoProcessingService
    |
Java ProcessBuilder
    |
FFmpeg
    |
HLS playlist and video segments
```

### Processing Output

Each processing attempt must use a new output directory
under an application-controlled parent directory.

Example:

```text
attempt-1/
├── index.m3u8
├── segment_000.ts
├── segment_001.ts
├── segment_002.ts
└── ffmpeg.log
```

The original input video is preserved.

The FFmpeg log file is intended for internal diagnostics
and must not be exposed through the streaming API.

### Manual MP4-to-HLS Conversion

Use a valid MP4 file that you have permission to process.
Run the following command in a separate test directory
with an empty output folder.

```powershell
New-Item -ItemType Directory output

ffmpeg -hide_banner -n -i input.mp4 `
  -map 0:v:0 -map "0:a:0?" `
  -c:v libx264 -preset fast -crf 23 `
  -pix_fmt yuv420p -flags +cgop `
  -force_key_frames "expr:gte(t,n_forced*6)" `
  -c:a aac -b:a 128k `
  -f hls -hls_time 6 `
  -hls_playlist_type vod `
  -hls_segment_type mpegts `
  -hls_flags independent_segments `
  -hls_segment_filename "output/segment_%03d.ts" `
  output/index.m3u8
```

Open the generated index.m3u8 using VLC Media Player
to verify local playback.

### Automated Testing

Run the video processing tests:

```powershell
.\mvnw.cmd "-Dtest=FFmpegVideoProcessingServiceTests" test
```

Test coverage includes:

- Successful MP4-to-HLS conversion
- Missing input file
- Invalid video file
- FFmpeg executable failure
- Processing timeout using Mockito
- Playlist and segment reference validation

The integration-style tests require FFmpeg to be installed.

### Failure Handling

When processing fails, the service attempts to terminate
the FFmpeg process and remove incomplete output from the
current processing attempt.

The original uploaded video is not deleted.

### Current Limitations

- Single-quality HLS output
- Synchronous processing service
- Local filesystem processing
- No adaptive bitrate streaming
- No message queue or distributed worker integration
- Not yet connected to the video upload workflow
- Cleanup following an unexpected JVM crash is not implemented

## Automatic Video Processing and Metadata Extraction

StreamForge supports automatic video processing using FFprobe, FFmpeg, PostgreSQL and Spring Scheduler.

### Database migration

Apply `db/schema/002_add_video_metadata.sql` once after the initial database schema has been created.

### Configuration

| Environment variable | Default |
|---|---|
| `FFPROBE_PATH` | ffprobe |
| `FFPROBE_TIMEOUT_SECONDS` | 30 |
| `FFMPEG_PATH` | ffmpeg |
| `FFMPEG_TIMEOUT_SECONDS` | 300 |
| `AUTO_PROCESSING_ENABLED` | false |
| `PROCESSING_POLL_DELAY_MS` | 2000 |

### Enable automatic processing

```powershell
$env:AUTO_PROCESSING_ENABLED="true"
.\mvnw.cmd spring-boot:run
```

### Video lifecycle

UPLOADING → UPLOADED → PROCESSING → READY

Processing failures result in FAILED status.

### HLS playback

```http
GET /api/videos/{videoId}/hls/index.m3u8
```

### Verification

- FFprobe metadata extraction.
- Atomic video claiming.
- Transactional lifecycle management.
- FFmpeg HLS generation.
- Automatic background processing.
- Successful end-to-end playback using VLC.
- 116 automated tests: 115 passed, 1 skipped, 0 failures, 0 errors.

### Known limitations

- Local filesystem storage.
- Single-rendition HLS output.
- Automatic recovery of stuck processing jobs is pending.
- Processed HLS file cleanup after video deletion is pending.
- Distributed processing with message queues is pending.


## Video Processing Reliability and Recovery

StreamForge implements lease-based video processing, automatic retries,
worker failure recovery and isolated HLS output generation.

### Processing Lifecycle

- UPLOADING — Video upload is in progress.
- UPLOADED — Video is waiting for processing or retry.
- PROCESSING — A worker owns an active processing attempt.
- READY — HLS output is available for playback.
- FAILED — Processing failed permanently or exhausted its retry budget.

### Reliability Features

- Atomic video claiming using conditional database updates.
- Unique processing attempt IDs.
- Time-limited processing leases.
- Automatic heartbeat-based lease renewal.
- Ownership validation before database updates.
- Automatic retries with exponential backoff.
- Classification of retryable and permanent failures.
- Expired lease recovery using PostgreSQL row locking.
- Attempt-specific HLS output isolation.
- Scheduled cleanup of abandoned processing attempts.

### HLS Storage Structure

```text
processed/
    {videoId}/
        {attemptId}/
            index.m3u8
            segment_000.ts
            segment_001.ts
```

The database stores the successfully published playlist key.
Playback requests resolve files using that key.

Existing legacy HLS directories remain supported.

### Playback Endpoints

```http
GET /api/videos/{videoId}/hls/index.m3u8
GET /api/videos/{videoId}/hls/segment_000.ts
```

### Database Migration

Apply the database migrations in order when setting up a new database.

1. db/schema/001_create_videos.sql
2. db/schema/002_add_video_metadata.sql
3. db/schema/003_add_processing_recovery.sql

Recovery-related columns include:

- processing_attempt_id
- lease_until
- retry_count
- next_retry_at
- last_error

### Worker Crash Recovery

The recovery scheduler periodically identifies expired processing leases.

Eligible videos are scheduled for another processing attempt according
to the configured retry policy. Videos that exhaust their retry budget
transition to FAILED.

Stale workers cannot complete a newer processing attempt.

### Abandoned Output Cleanup

Cleanup supports configurable retention periods and dry-run mode.

Published output, active processing attempts, recent files and
unrecognized directory structures are protected from cleanup.

Keep dry-run enabled until cleanup candidates have been reviewed.

### Running Tests

Windows PowerShell:

```powershell
.\mvnw.cmd clean test
```

Linux and macOS:

```bash
./mvnw clean test
```

### Known Limitations

- Processing uses local filesystem storage.
- Cleanup skips output directories whose database records are missing.
- Filesystem operations cannot be rolled back by database transactions.
- Processing and recovery currently use database polling.