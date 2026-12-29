package com.eduroom.backend.realtime;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WhiteboardStateRepository extends JpaRepository<WhiteboardState, Long> {

    Optional<WhiteboardState> findBySessionIdAndDeletedAtIsNull(Long sessionId);
}
