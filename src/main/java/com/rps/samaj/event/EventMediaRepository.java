package com.rps.samaj.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface EventMediaRepository extends JpaRepository<EventMedia, Long> {

    List<EventMedia> findByEventIdInOrderByEventIdAscSortOrderAscIdAsc(List<Long> eventIds);

    @Modifying
    @Query("delete from EventMedia m where m.eventId = :eventId")
    void deleteByEventId(@Param("eventId") Long eventId);
}
