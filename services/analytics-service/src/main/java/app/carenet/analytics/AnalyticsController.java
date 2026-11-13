package app.carenet.analytics;

import app.carenet.common.ApiException;
import app.carenet.common.Caller;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/analytics")
public class AnalyticsController {
    static final List<String> BANDS = List.of("0-17", "18-34", "35-49", "50-64", "65+");
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ZoneId zone;

    public AnalyticsController(JdbcTemplate jdbc, Clock clock, @Value("${carenet.timezone:Asia/Kolkata}") String zone) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
    }

    static String band(int age) {
        if (age < 18) return "0-17";
        if (age < 35) return "18-34";
        if (age < 50) return "35-49";
        if (age < 65) return "50-64";
        return "65+";
    }

    record Day(LocalDate date, long registered, long removed) {}

    record Recent(String type, String patientId, String actor, Instant occurredAt) {}

    @GetMapping("/summary")
    public Map<String, Object> summary(HttpServletRequest req, @RequestParam(defaultValue = "30") int days) {
        Caller.from(req);
        if (days < 1 || days > 365) throw ApiException.invalid("days", "Days must be between 1 and 365");
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate from = today.minusDays(days - 1L);
        Instant since = from.atStartOfDay(zone).toInstant();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("from", from);
        out.put("to", today);
        out.put("timezone", zone.getId());

        Map<String, Long> counts = new HashMap<>();
        jdbc.query("select event_type, count(*) from seen_event group by event_type", rs -> { counts.put(rs.getString(1), rs.getLong(2)); });
        long current = jdbc.queryForObject("select count(*) from patient_profile where removed_at is null", Long.class);
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("currentPatients", current);
        totals.put("registered", counts.getOrDefault("PATIENT_CREATED", 0L));
        totals.put("updated", counts.getOrDefault("PATIENT_UPDATED", 0L));
        totals.put("removed", counts.getOrDefault("PATIENT_DELETED", 0L));
        totals.put("eventsProcessed", counts.values().stream().mapToLong(Long::longValue).sum());
        totals.put("rejectedMessages", jdbc.queryForObject("select count(*) from rejected_message", Long.class));
        out.put("totals", totals);

        // daily registrations and removals, in the clinic's timezone, with empty days filled in
        Map<LocalDate, long[]> perDay = new TreeMap<>();
        for (LocalDate d = from; !d.isAfter(today); d = d.plusDays(1)) perDay.put(d, new long[2]);
        jdbc.query("select event_type, occurred_at from seen_event where occurred_at >= ? and event_type in ('PATIENT_CREATED','PATIENT_DELETED')",
                rs -> {
                    LocalDate d = rs.getTimestamp(2).toInstant().atZone(zone).toLocalDate();
                    long[] c = perDay.get(d);
                    if (c != null) c[rs.getString(1).equals("PATIENT_CREATED") ? 0 : 1]++;
                }, Timestamp.from(since));
        out.put("daily", perDay.entrySet().stream().map(e -> new Day(e.getKey(), e.getValue()[0], e.getValue()[1])).toList());
        out.put("registeredInPeriod", perDay.values().stream().mapToLong(c -> c[0]).sum());

        Map<String, Long> bands = new LinkedHashMap<>();
        BANDS.forEach(b -> bands.put(b, 0L));
        long unknownAge = 0;
        Map<String, Long> genders = new LinkedHashMap<>();
        for (String g : List.of("FEMALE", "MALE", "OTHER", "UNDISCLOSED")) genders.put(g, 0L);
        List<Map<String, Object>> rows = jdbc.queryForList("select gender, birth_year from patient_profile where removed_at is null");
        for (var r : rows) {
            Object by = r.get("birth_year");
            if (by == null) unknownAge++;
            else bands.merge(band(today.getYear() - ((Number) by).intValue()), 1L, Long::sum);
            String g = (String) r.get("gender");
            genders.merge(g == null ? "UNDISCLOSED" : g, 1L, Long::sum);
        }
        if (unknownAge > 0) bands.put("unknown", unknownAge);
        out.put("ageBands", bands);
        out.put("gender", genders);

        out.put("topStaff", jdbc.query("""
                        select actor, count(*) n from seen_event
                        where event_type = 'PATIENT_CREATED' and actor is not null and occurred_at >= ?
                        group by actor order by n desc, actor limit 5""",
                (rs, i) -> Map.of("actor", rs.getString(1), "registered", rs.getLong(2)), Timestamp.from(since)));
        out.put("recent", jdbc.query("select event_type, patient_id, actor, occurred_at from seen_event order by occurred_at desc, received_at desc limit 15",
                (rs, i) -> new Recent(rs.getString(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant())));
        return out;
    }
}
