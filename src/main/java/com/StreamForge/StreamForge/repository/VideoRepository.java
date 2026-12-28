package com.StreamForge.StreamForge.repository;

import com.StreamForge.StreamForge.entity.Video;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface VideoRepository
        extends JpaRepository<Video, UUID> {

}