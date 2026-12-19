package com.agentic.shortener.analytics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClickEventRepository extends JpaRepository<ClickEvent, Long> {

    @Query("""
            select count(c) from ClickEvent c
            where c.linkId = :linkId and c.day >= :from and c.bot = :bot""")
    long countClicks(@Param("linkId") long linkId, @Param("from") LocalDate from, @Param("bot") boolean bot);

    @Query("""
            select count(distinct c.visitorHash) from ClickEvent c
            where c.linkId = :linkId and c.day >= :from and c.bot = false""")
    long countUniqueVisitors(@Param("linkId") long linkId, @Param("from") LocalDate from);

    @Query("""
            select c.day, count(c), count(distinct c.visitorHash) from ClickEvent c
            where c.linkId = :linkId and c.day >= :from and c.bot = false
            group by c.day order by c.day""")
    List<Object[]> clicksByDay(@Param("linkId") long linkId, @Param("from") LocalDate from);

    @Query("""
            select coalesce(c.referrerHost, '(direct)'), count(c) from ClickEvent c
            where c.linkId = :linkId and c.day >= :from and c.bot = false
            group by coalesce(c.referrerHost, '(direct)') order by count(c) desc""")
    List<Object[]> topReferrers(@Param("linkId") long linkId, @Param("from") LocalDate from, Pageable page);

    @Query("""
            select c.device, count(c) from ClickEvent c
            where c.linkId = :linkId and c.day >= :from and c.bot = false
            group by c.device order by count(c) desc""")
    List<Object[]> byDevice(@Param("linkId") long linkId, @Param("from") LocalDate from);

    @Query("""
            select c.browser, count(c) from ClickEvent c
            where c.linkId = :linkId and c.day >= :from and c.bot = false
            group by c.browser order by count(c) desc""")
    List<Object[]> byBrowser(@Param("linkId") long linkId, @Param("from") LocalDate from);

    @Query("select count(c) from ClickEvent c where c.linkId = :linkId and c.bot = false")
    long countAllTimeClicks(@Param("linkId") long linkId);

    @Query("select max(c.occurredAt) from ClickEvent c where c.linkId = :linkId and c.bot = false")
    Instant lastClickAt(@Param("linkId") long linkId);
}
