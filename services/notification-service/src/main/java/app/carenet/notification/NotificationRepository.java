package app.carenet.notification;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {
    boolean existsByEventId(String eventId);

    List<Notification> findTop20ByStatusOrderByCreatedAtAsc(String status);

    @Query("""
            select n from Notification n
            where (:status is null or n.status = :status)
              and (:q is null or lower(n.recipient) like :q escape '!' or lower(n.subject) like :q escape '!')""")
    Page<Notification> search(String status, String q, Pageable page);

    @Query("select n.status, count(n) from Notification n group by n.status")
    List<Object[]> countByStatus();
}
