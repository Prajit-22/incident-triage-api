package dev.prajit.triage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:triage;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class IncidentControllerTest {
    @Autowired MockMvc mvc;
    @Autowired IncidentRepository repository;
    @Autowired IncidentEventRepository eventRepository;
    @BeforeEach void clear() { eventRepository.deleteAll(); repository.deleteAll(); }
    private String payload(String severity) {
        return "{\"title\":\"Unusual login\",\"description\":\"Multiple failed attempts\",\"severity\":\"" + severity + "\"}";
    }
    private long create() throws Exception {
        String body = mvc.perform(post("/api/incidents").contentType("application/json").content(payload("HIGH")))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("OPEN"))
            .andReturn().getResponse().getContentAsString();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();
    }
    private java.time.Instant createdAt(long id) throws Exception {
        String body = mvc.perform(get("/api/incidents/{id}", id)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return java.time.Instant.parse(
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("createdAt").asText());
    }
    @Test void createAndFetch() throws Exception {
        long id = create();
        mvc.perform(get("/api/incidents/{id}", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.title").value("Unusual login"))
            .andExpect(jsonPath("$.severity").value("HIGH"));
    }
    @Test void rejectsInvalidPayload() throws Exception {
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"\",\"description\":\"x\",\"severity\":\"LOW\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/incidents").contentType("application/json").content(payload("INVALID")))
            .andExpect(status().isBadRequest());
    }
    @Test void missingAndBadPagination() throws Exception {
        mvc.perform(get("/api/incidents/999999")).andExpect(status().isNotFound());
        mvc.perform(get("/api/incidents?size=101")).andExpect(status().isBadRequest());
    }
    @Test void filterAndPage() throws Exception {
        long id = create();
        mvc.perform(post("/api/incidents").contentType("application/json").content(payload("LOW"))).andExpect(status().isCreated());
        mvc.perform(get("/api/incidents?severity=HIGH&status=OPEN&size=1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) id));
    }
    @Test void updateAndNoReopen() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RESOLVED"));
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"OPEN\"}"))
            .andExpect(status().isConflict());
    }
    @Test void validationErrorsNameTheBadFields() throws Exception {
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"\",\"description\":\"x\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("Invalid incident payload"))
            .andExpect(jsonPath("$.fields.title").exists())
            .andExpect(jsonPath("$.fields.severity").exists())
            .andExpect(jsonPath("$.fields.description").doesNotExist());
    }
    @Test void rejectsOverlongTitle() throws Exception {
        String longTitle = "t".repeat(121);
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"" + longTitle + "\",\"description\":\"x\",\"severity\":\"LOW\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.title").exists());
    }
    @Test void malformedJsonAndBadFiltersAreBadRequests() throws Exception {
        mvc.perform(post("/api/incidents").contentType("application/json").content("{not json"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents?status=BOGUS")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents?severity=BOGUS")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents?page=-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents/abc")).andExpect(status().isBadRequest());
    }
    @Test void statusUpdateOnMissingIncidentIsNotFound() throws Exception {
        mvc.perform(patch("/api/incidents/{id}/status", 999999).contentType("application/json")
            .content("{\"status\":\"INVESTIGATING\"}")).andExpect(status().isNotFound());
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"BOGUS\"}")).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{}")).andExpect(status().isBadRequest());
    }
    @Test void resolvedStaysResolvedOnRepeat() throws Exception {
        long id = create();
        for (int i = 0; i < 2; i++)
            mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
                .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
    }
    @Test void newestIncidentsComeFirst() throws Exception {
        long first = create();
        long second = create();
        mvc.perform(get("/api/incidents")).andExpect(status().isOk())
            .andExpect(jsonPath("$.content[0].id").value((int) second))
            .andExpect(jsonPath("$.content[1].id").value((int) first));
    }
    @Test void rejectsPaginationOffsetsBeyondJpaLimit() throws Exception {
        mvc.perform(get("/api/incidents?page=2147483647&size=100"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents?page=21474837&size=100&status=OPEN"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents?page=21474837&size=100&severity=HIGH"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents?page=21474837&size=100&status=OPEN&severity=HIGH"))
            .andExpect(status().isBadRequest());
    }
    @Test void acceptsLargePagesWithinJpaOffsetLimit() throws Exception {
        mvc.perform(get("/api/incidents?page=21474836&size=100"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(get("/api/incidents?page=2147483647&size=1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
    }
    @Test void summaryOfEmptyStoreIsZeroFilled() throws Exception {
        mvc.perform(get("/api/incidents/summary")).andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0))
            .andExpect(jsonPath("$.byStatus.OPEN").value(0))
            .andExpect(jsonPath("$.byStatus.INVESTIGATING").value(0))
            .andExpect(jsonPath("$.byStatus.RESOLVED").value(0))
            .andExpect(jsonPath("$.bySeverity.LOW").value(0))
            .andExpect(jsonPath("$.bySeverity.CRITICAL").value(0));
    }
    @Test void resolvingSetsResolvedAtOnce() throws Exception {
        long id = create();
        mvc.perform(get("/api/incidents/{id}", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.resolvedAt").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resolvedAt").isNotEmpty());
        // Compare against the stored value: H2 rounds timestamps to micros, so the
        // write response's nanosecond value need not match what later reads return.
        String resolvedAt = repository.findById(id).orElseThrow().resolvedAt.toString();
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resolvedAt").value(resolvedAt));
        java.time.Instant resolved = repository.findById(id).orElseThrow().resolvedAt;
        java.time.Instant created = repository.findById(id).orElseThrow().createdAt;
        org.junit.jupiter.api.Assertions.assertFalse(resolved.isBefore(created));
    }
    @Test void summaryAveragesResolutionTime() throws Exception {
        long first = create();
        long second = create();
        for (long id : new long[]{first, second})
            mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
                .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
        double expected = 0;
        for (long id : new long[]{first, second}) {
            Incident incident = repository.findById(id).orElseThrow();
            expected += java.time.Duration.between(incident.createdAt, incident.resolvedAt).toMillis() / 1000.0;
        }
        expected = Math.round(expected / 2 * 10.0) / 10.0;
        mvc.perform(get("/api/incidents/summary")).andExpect(status().isOk())
            .andExpect(jsonPath("$.averageResolutionSeconds").value(expected));
    }
    @Test void summaryWithoutResolutionsHasNullAverage() throws Exception {
        create();
        mvc.perform(get("/api/incidents/summary")).andExpect(status().isOk())
            .andExpect(jsonPath("$.averageResolutionSeconds").value(org.hamcrest.Matchers.nullValue()));
    }
    @Test void summaryCountsByStatusAndSeverity() throws Exception {
        long first = create();
        create();
        mvc.perform(post("/api/incidents").contentType("application/json").content(payload("LOW")))
            .andExpect(status().isCreated());
        mvc.perform(patch("/api/incidents/{id}/status", first).contentType("application/json").content("{\"status\":\"RESOLVED\"}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/incidents/summary")).andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(3))
            .andExpect(jsonPath("$.byStatus.OPEN").value(2))
            .andExpect(jsonPath("$.byStatus.INVESTIGATING").value(0))
            .andExpect(jsonPath("$.byStatus.RESOLVED").value(1))
            .andExpect(jsonPath("$.bySeverity.HIGH").value(2))
            .andExpect(jsonPath("$.bySeverity.LOW").value(1))
            .andExpect(jsonPath("$.bySeverity.MEDIUM").value(0));
    }
    @Test void searchMatchesTitleAndDescriptionCaseInsensitively() throws Exception {
        long login = create(); // title "Unusual login", description "Multiple failed attempts"
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"Disk full\",\"description\":\"No space left on /var\",\"severity\":\"MEDIUM\"}"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/incidents?q=LOGIN")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) login));
        mvc.perform(get("/api/incidents").param("q", "failed attempts")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) login));
        mvc.perform(get("/api/incidents?q=space")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].title").value("Disk full"));
    }
    @Test void searchCombinesWithStatusAndSeverity() throws Exception {
        long first = create();
        long second = create();
        mvc.perform(patch("/api/incidents/{id}/status", second).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents?q=login&status=RESOLVED")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) second));
        mvc.perform(get("/api/incidents?q=login&severity=LOW")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/incidents?q=login&severity=HIGH&status=OPEN")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) first));
    }
    @Test void searchWithoutMatchIsEmptyAndBlankIsNoFilter() throws Exception {
        create();
        mvc.perform(get("/api/incidents?q=ransomware")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(0))
            .andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(get("/api/incidents?q=")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1));
    }
    @Test void searchTreatsPercentAsLiteralText() throws Exception {
        // '100%' must only match a real percent sign, not act as a LIKE wildcard.
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"Disk 100% full\",\"description\":\"No space left on /var\",\"severity\":\"HIGH\"}"))
            .andExpect(status().isCreated());
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"Disk 100 GB used\",\"description\":\"Check the quota\",\"severity\":\"LOW\"}"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/incidents").param("q", "100%")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].title").value("Disk 100% full"));
    }
    @Test void searchTreatsUnderscoreAsLiteralText() throws Exception {
        // '_' must only match a real underscore, not a single-character wildcard.
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"a_b service down\",\"description\":\"Underscore in the name\",\"severity\":\"HIGH\"}"))
            .andExpect(status().isCreated());
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"axb service down\",\"description\":\"No underscore here\",\"severity\":\"LOW\"}"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/incidents").param("q", "a_b")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].title").value("a_b service down"));
    }
    @Test void listFiltersByCreatedWindow() throws Exception {
        long older = create();
        long newer = create();
        java.time.Instant newerAt = createdAt(newer);
        java.time.Instant olderAt = createdAt(older);
        mvc.perform(get("/api/incidents").param("created_after", newerAt.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) newer));
        mvc.perform(get("/api/incidents").param("created_before", olderAt.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) older));
        mvc.perform(get("/api/incidents")
                .param("created_after", olderAt.toString())
                .param("created_before", newerAt.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(2));
    }
    @Test void createdWindowBoundariesAreInclusive() throws Exception {
        long id = create();
        java.time.Instant at = createdAt(id);
        mvc.perform(get("/api/incidents").param("created_after", at.toString()))
            .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/incidents").param("created_after", at.plusSeconds(1).toString()))
            .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/incidents").param("created_before", at.toString()))
            .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/incidents").param("created_before", at.minusSeconds(1).toString()))
            .andExpect(jsonPath("$.totalElements").value(0));
    }
    @Test void createdWindowCombinesWithKeywordSearch() throws Exception {
        long id = create(); // title "Unusual login"
        java.time.Instant at = createdAt(id);
        mvc.perform(get("/api/incidents").param("q", "login").param("created_after", at.toString()))
            .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/incidents").param("q", "login")
                .param("created_after", at.plusSeconds(1).toString()))
            .andExpect(jsonPath("$.totalElements").value(0));
    }
    @Test void createdWindowRejectsBadValues() throws Exception {
        create();
        mvc.perform(get("/api/incidents").param("created_after", "last-tuesday"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents")
                .param("created_after", "2026-11-03T12:00:00Z")
                .param("created_before", "2026-11-03T11:00:00Z"))
            .andExpect(status().isBadRequest());
    }
    @Test void updateSeverityRetriagesIncident() throws Exception {
        long id = create(); // HIGH
        mvc.perform(patch("/api/incidents/{id}/severity", id).contentType("application/json")
            .content("{\"severity\":\"CRITICAL\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.severity").value("CRITICAL"));
        mvc.perform(get("/api/incidents/{id}", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.severity").value("CRITICAL"));
        mvc.perform(get("/api/incidents?severity=CRITICAL"))
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) id));
        mvc.perform(get("/api/incidents?severity=HIGH"))
            .andExpect(jsonPath("$.totalElements").value(0));
    }
    @Test void updateSeverityLeavesStatusAndTimestampsAlone() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
        String resolvedAt = repository.findById(id).orElseThrow().resolvedAt.toString();
        // Post-incident review re-rating: allowed even after resolution.
        mvc.perform(patch("/api/incidents/{id}/severity", id).contentType("application/json")
            .content("{\"severity\":\"LOW\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("RESOLVED"))
            .andExpect(jsonPath("$.severity").value("LOW"))
            .andExpect(jsonPath("$.resolvedAt").value(resolvedAt));
    }
    @Test void updateSeverityValidatesInput() throws Exception {
        mvc.perform(patch("/api/incidents/{id}/severity", 999999).contentType("application/json")
            .content("{\"severity\":\"LOW\"}")).andExpect(status().isNotFound());
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/severity", id).contentType("application/json")
            .content("{\"severity\":\"BOGUS\"}")).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/incidents/{id}/severity", id).contentType("application/json")
            .content("{}")).andExpect(status().isBadRequest());
    }

    @Test void createRecordsACreatedEvent() throws Exception {
        long id = create();
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].kind").value("CREATED"))
            .andExpect(jsonPath("$[0].toValue").value("OPEN"))
            .andExpect(jsonPath("$[0].fromValue").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$[0].happenedAt").exists());
    }
    @Test void statusChangesAreRecordedInOrder() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"INVESTIGATING\"}")).andExpect(status().isOk());
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[1].kind").value("STATUS_CHANGED"))
            .andExpect(jsonPath("$[1].fromValue").value("OPEN"))
            .andExpect(jsonPath("$[1].toValue").value("INVESTIGATING"))
            .andExpect(jsonPath("$[2].kind").value("STATUS_CHANGED"))
            .andExpect(jsonPath("$[2].fromValue").value("INVESTIGATING"))
            .andExpect(jsonPath("$[2].toValue").value("RESOLVED"));
    }
    @Test void repeatStatusPatchRecordsNoExtraEvent() throws Exception {
        long id = create();
        for (int i = 0; i < 2; i++)
            mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
                .content("{\"status\":\"INVESTIGATING\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].kind").value("STATUS_CHANGED"));
    }
    @Test void severityChangeIsRecordedWithoutTouchingStatus() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/severity", id).contentType("application/json")
            .content("{\"severity\":\"CRITICAL\"}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("OPEN"));
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].kind").value("SEVERITY_CHANGED"))
            .andExpect(jsonPath("$[1].fromValue").value("HIGH"))
            .andExpect(jsonPath("$[1].toValue").value("CRITICAL"));
    }
    @Test void rejectedReopenRecordsNoEvent() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
        mvc.perform(patch("/api/incidents/{id}/status", id).contentType("application/json")
            .content("{\"status\":\"OPEN\"}")).andExpect(status().isConflict());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2));
    }
    @Test void eventsForMissingIncidentAre404() throws Exception {
        mvc.perform(get("/api/incidents/999999/events")).andExpect(status().isNotFound());
    }
    @Test void dueSetIsRecordedAsTimelineEvent() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":\"2099-06-01T12:00:00Z\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].kind").value("DUE_CHANGED"))
            .andExpect(jsonPath("$[1].fromValue").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$[1].toValue").value("2099-06-01T12:00:00Z"))
            .andExpect(jsonPath("$[1].happenedAt").exists());
    }
    @Test void dueMoveAndClearAreRecordedInOrder() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":\"2099-06-01T12:00:00Z\"}")).andExpect(status().isOk());
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":\"2100-01-01T00:00:00Z\"}")).andExpect(status().isOk());
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":null}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(4))
            .andExpect(jsonPath("$[2].kind").value("DUE_CHANGED"))
            .andExpect(jsonPath("$[2].fromValue").value("2099-06-01T12:00:00Z"))
            .andExpect(jsonPath("$[2].toValue").value("2100-01-01T00:00:00Z"))
            .andExpect(jsonPath("$[3].kind").value("DUE_CHANGED"))
            .andExpect(jsonPath("$[3].fromValue").value("2100-01-01T00:00:00Z"))
            .andExpect(jsonPath("$[3].toValue").value(org.hamcrest.Matchers.nullValue()));
    }
    @Test void repeatDuePatchRecordsNoExtraEvent() throws Exception {
        long id = create();
        for (int i = 0; i < 2; i++)
            mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
                .content("{\"dueAt\":\"2099-06-01T12:00:00Z\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[1].kind").value("DUE_CHANGED"));
    }
    @Test void clearingAnUnsetDueRecordsNoEvent() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":null}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1));
    }
    @Test void createWithDueAtRecordsOnlyTheCreatedEvent() throws Exception {
        String body = mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"Cert expiring\",\"description\":\"TLS cert expires\",\"severity\":\"MEDIUM\",\"dueAt\":\"2099-01-01T00:00:00Z\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();
        mvc.perform(get("/api/incidents/{id}/events", id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].kind").value("CREATED"));
    }

    @Test void createWithDueDateRoundTrips() throws Exception {
        String body = mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"Cert expiring\",\"description\":\"TLS cert expires\",\"severity\":\"MEDIUM\",\"dueAt\":\"2099-01-01T00:00:00Z\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.dueAt").value("2099-01-01T00:00:00Z"))
            .andReturn().getResponse().getContentAsString();
        long id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();
        mvc.perform(get("/api/incidents/{id}", id)).andExpect(jsonPath("$.dueAt").value("2099-01-01T00:00:00Z"));
        long plain = create();
        mvc.perform(get("/api/incidents/{id}", plain)).andExpect(jsonPath("$.dueAt").doesNotExist());
    }
    @Test void updateDueSetsAndClearsTheDeadline() throws Exception {
        long id = create();
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":\"2099-06-01T12:00:00Z\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.dueAt").value("2099-06-01T12:00:00Z"));
        mvc.perform(patch("/api/incidents/{id}/due", id).contentType("application/json")
            .content("{\"dueAt\":null}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.dueAt").doesNotExist());
    }
    @Test void updateDueOnMissingIncidentIs404() throws Exception {
        mvc.perform(patch("/api/incidents/999999/due").contentType("application/json")
            .content("{\"dueAt\":\"2099-06-01T12:00:00Z\"}"))
            .andExpect(status().isNotFound());
    }
    @Test void createRejectsAnUnparseableDueDate() throws Exception {
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"t\",\"description\":\"d\",\"severity\":\"LOW\",\"dueAt\":\"next-friday\"}"))
            .andExpect(status().isBadRequest());
    }
    @Test void overdueFilterFlagsOnlyOpenPastDueWork() throws Exception {
        java.util.function.Consumer<String> seed = due -> {
            try {
                mvc.perform(post("/api/incidents").contentType("application/json")
                    .content("{\"title\":\"due " + due + "\",\"description\":\"d\",\"severity\":\"LOW\"" +
                        (due == null ? "" : ",\"dueAt\":\"" + due + "\"") + "}"))
                    .andExpect(status().isCreated());
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        seed.accept("2020-01-01T00:00:00Z"); // overdue, open
        seed.accept("2099-01-01T00:00:00Z"); // due later, open
        seed.accept(null);                   // no deadline
        // A resolved incident past its due date is not overdue.
        String resolvedBody = mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"old resolved\",\"description\":\"d\",\"severity\":\"LOW\",\"dueAt\":\"2020-01-01T00:00:00Z\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long resolvedId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(resolvedBody).get("id").asLong();
        mvc.perform(patch("/api/incidents/{id}/status", resolvedId).contentType("application/json")
            .content("{\"status\":\"RESOLVED\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/incidents?overdue=true"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].title").value("due 2020-01-01T00:00:00Z"));
        mvc.perform(get("/api/incidents?overdue=false"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(3));
    }
    @Test void summaryCountsOverdueOpenIncidents() throws Exception {
        mvc.perform(get("/api/incidents/summary"))
            .andExpect(jsonPath("$.overdueOpen").value(0));
        mvc.perform(post("/api/incidents").contentType("application/json")
            .content("{\"title\":\"late\",\"description\":\"d\",\"severity\":\"HIGH\",\"dueAt\":\"2020-01-01T00:00:00Z\"}"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/incidents/summary"))
            .andExpect(jsonPath("$.overdueOpen").value(1));
    }

    private long createWithDue(String severity, String dueAt) throws Exception {
        String body = mvc.perform(post("/api/incidents").contentType("application/json")
                .content("{\"title\":\"Deadline item\",\"description\":\"has a deadline\",\"severity\":\"" + severity
                    + "\",\"dueAt\":\"" + dueAt + "\"}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();
    }
    @Test void dueWindowFiltersByDeadline() throws Exception {
        java.time.Instant base = java.time.Instant.now().plusSeconds(86400);
        long inWindow = createWithDue("HIGH", base.plusSeconds(2L * 86400).toString());
        createWithDue("HIGH", base.plusSeconds(10L * 86400).toString());   // after the window
        create();                                                          // no deadline
        mvc.perform(get("/api/incidents")
                .param("due_after", base.toString())
                .param("due_before", base.plusSeconds(5L * 86400).toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) inWindow));
    }
    @Test void dueWindowBoundsAreInclusive() throws Exception {
        java.time.Instant due = java.time.Instant.now().plusSeconds(3L * 86400);
        long id = createWithDue("MEDIUM", due.toString());
        // Compare against the stored value, not the locally generated one: the
        // database can round the timestamp, and on newer JDKs Instant.now()
        // is precise enough for the round-trip to differ.
        String body = mvc.perform(get("/api/incidents/{id}", id)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        java.time.Instant stored = java.time.Instant.parse(
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("dueAt").asText());
        mvc.perform(get("/api/incidents").param("due_after", stored.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/incidents").param("due_before", stored.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/incidents").param("due_after", stored.plusSeconds(1).toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/incidents").param("due_before", stored.minusSeconds(1).toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }
    @Test void dueWindowOpenEndedAfter() throws Exception {
        java.time.Instant base = java.time.Instant.now().plusSeconds(86400);
        createWithDue("LOW", base.plusSeconds(86400).toString());
        long later = createWithDue("LOW", base.plusSeconds(9L * 86400).toString());
        mvc.perform(get("/api/incidents").param("due_after", base.plusSeconds(5L * 86400).toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) later));
    }
    @Test void rejectsInvertedDueWindow() throws Exception {
        java.time.Instant base = java.time.Instant.now().plusSeconds(86400);
        mvc.perform(get("/api/incidents")
                .param("due_after", base.plusSeconds(86400).toString())
                .param("due_before", base.toString()))
            .andExpect(status().isBadRequest());
    }
    @Test void dueSoonKeepsOnlyOpenWorkDueInsideTheWindow() throws Exception {
        long soon = createWithDue("HIGH", java.time.Instant.now().plusSeconds(12L * 3600).toString());
        createWithDue("HIGH", java.time.Instant.now().plusSeconds(10L * 86400).toString()); // too far out
        createWithDue("HIGH", "2020-01-01T00:00:00Z");                                        // already overdue
        create();                                                                              // no deadline
        // A resolved incident due inside the window is not upcoming work.
        String resolved = mvc.perform(post("/api/incidents").contentType("application/json")
                .content("{\"title\":\"resolved soon\",\"description\":\"d\",\"severity\":\"LOW\""
                    + ",\"dueAt\":\"" + java.time.Instant.now().plusSeconds(6L * 3600) + "\"}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long resolvedId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(resolved).get("id").asLong();
        mvc.perform(patch("/api/incidents/{id}/status", resolvedId).contentType("application/json")
                .content("{\"status\":\"RESOLVED\"}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/incidents").param("due_within_hours", "24"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) soon));
    }
    @Test void dueSoonWindowEdges() throws Exception {
        // Due 12 hours + 30 seconds out: a 12-hour window misses it, a 13-hour
        // one catches it. Margins are wide enough for clock rounding on any JDK.
        createWithDue("MEDIUM", java.time.Instant.now().plusSeconds(12L * 3600 + 30).toString());
        mvc.perform(get("/api/incidents").param("due_within_hours", "12"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/incidents").param("due_within_hours", "13"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }
    @Test void dueSoonRejectsBadHours() throws Exception {
        for (String bad : new String[]{"0", "-4", "721"})
            mvc.perform(get("/api/incidents").param("due_within_hours", bad))
                .andExpect(status().isBadRequest());
    }
    @Test void dueSoonCannotCombineWithDueWindow() throws Exception {
        java.time.Instant base = java.time.Instant.now().plusSeconds(86400);
        mvc.perform(get("/api/incidents")
                .param("due_within_hours", "24")
                .param("due_before", base.toString()))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents")
                .param("due_within_hours", "24")
                .param("due_after", base.toString()))
            .andExpect(status().isBadRequest());
    }
    @Test void dueWindowCombinesWithOtherFilters() throws Exception {
        java.time.Instant base = java.time.Instant.now().plusSeconds(86400);
        long match = createWithDue("HIGH", base.plusSeconds(86400).toString());
        createWithDue("LOW", base.plusSeconds(86400).toString());  // same window, other severity
        mvc.perform(get("/api/incidents")
                .param("severity", "HIGH")
                .param("due_after", base.toString())
                .param("due_before", base.plusSeconds(2L * 86400).toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].id").value((int) match));
    }
}
