package com.StreamForge.StreamForge;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import com.StreamForge.StreamForge.repository.VideoRepository;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.StreamForge.StreamForge.entity.Video;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class StreamForgeApplicationTests {

	@Autowired
	private VideoRepository videoRepository;

	@Test
	void databaseRepositoryWorks() {

		long count = videoRepository.count();

		assertTrue(count >= 0);
	}

	@Test
	void contextLoads() {
	}

	@PersistenceContext
	private EntityManager entityManager;

	@Test
	@Transactional
	void videoLifecycleWorks() {

		Video video = new Video(
				"Test Video",
				"Testing automatic timestamps",
				"test.mp4",
				"videos/" + UUID.randomUUID() + ".mp4"
		);

		assertTrue(video.isNew());

		Video saved = videoRepository.saveAndFlush(video);

		assertNotNull(saved.getCreatedAt());
		assertNotNull(saved.getUpdatedAt());
		assertFalse(saved.isNew());

		UUID id = saved.getId();

		entityManager.clear();

		Video loaded = videoRepository.findById(id)
				.orElseThrow();

		Instant created = loaded.getCreatedAt();
		Instant previousUpdate = loaded.getUpdatedAt();

		loaded.updateTitle("Updated Test Video");

		videoRepository.flush();
		entityManager.clear();

		Video updated = videoRepository.findById(id)
				.orElseThrow();

		assertEquals("Updated Test Video", updated.getTitle());
		assertEquals(created, updated.getCreatedAt());

		assertFalse(
				updated.getUpdatedAt().isBefore(previousUpdate)
		);
	}

}
