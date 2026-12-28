CREATE TABLE videos (

                        id UUID PRIMARY KEY,

                        title VARCHAR(200) NOT NULL,

                        description TEXT,

                        original_filename TEXT NOT NULL,

                        storage_key TEXT NOT NULL UNIQUE,

                        file_size BIGINT CHECK (file_size > 0),

                        content_type VARCHAR(100),

                        duration BIGINT CHECK (duration >= 0),

                        status VARCHAR(20) NOT NULL
                            CHECK (status IN (
                                              'UPLOADING',
                                              'UPLOADED',
                                              'PROCESSING',
                                              'READY',
                                              'FAILED'
                                )),

                        hls_playlist_key TEXT,

                        created_at TIMESTAMPTZ NOT NULL,

                        updated_at TIMESTAMPTZ NOT NULL
);

