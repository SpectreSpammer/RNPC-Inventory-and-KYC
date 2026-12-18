package com.rnpc.inventory.files;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The /images/ allow-list (batch S1). The rule is checked against a mocked EntityManager; the
 * queries themselves are checked by Hibernate against the real entity classes without any database
 * connection, so a misspelt entity or field name fails here and not in production.
 */
class PublicImagesTest {

    private static final Pattern FROM = Pattern.compile("from (\\w+) ");

    /** Which file names each entity's records use. */
    private final Map<String, Set<String>> records = new HashMap<>();

    @SuppressWarnings("unchecked")
    private PublicImages images() {
        EntityManager entityManager = mock(EntityManager.class);
        when(entityManager.createQuery(anyString(), eq(Long.class))).thenAnswer(call -> {
            Matcher m = FROM.matcher(call.getArgument(0, String.class));
            assertTrue(m.find());
            String entity = m.group(1);
            AtomicReference<Object> name = new AtomicReference<>();
            TypedQuery<Long> query = mock(TypedQuery.class);
            when(query.setParameter(eq("name"), any())).thenAnswer(set -> {
                name.set(set.getArgument(1));
                return query;
            });
            when(query.getSingleResult()).thenAnswer(
                    run -> records.getOrDefault(entity, Set.of()).contains(name.get()) ? 1L : 0L);
            return query;
        });
        return new PublicImages(entityManager);
    }

    @Test
    void everyPartsCategorysPhotoIsPublic() {
        PublicImages images = images();
        for (String entity : new String[]{"CpuParts", "GpuParts", "MotherboardParts", "RamParts", "StorageParts",
                "PsuParts", "CaseParts", "CoolerParts", "LaptopParts", "CellphoneParts"}) {
            records.put(entity, Set.of(entity + ".png"));
            assertTrue(images.isPublic(entity + ".png"), entity);
        }
    }

    @Test
    void theShopsQrCodeIsPublic() {
        assertTrue(images().isPublic("maribank-qr.png"));
    }

    @Test
    void everyQrCodeThePagesShowExistsAndIsPublic() throws Exception {
        Matcher codes = Pattern.compile("'/images/([^']+)'")
                .matcher(Files.readString(Path.of("src/main/resources/static/js/payment-qr.js")));
        int found = 0;
        while (codes.find()) {
            String name = codes.group(1);
            assertTrue(Files.isRegularFile(Path.of("public/images", name)), name + " is missing");
            assertTrue(images().isPublic(name), name + " is not in PublicImages.SHOP_FILES");
            found++;
        }
        assertTrue(found > 0, "payment-qr.js names no code");
    }

    @Test
    void aPrivateUploadIsNeverPublicEvenIfAPartUsesTheSameName() {
        for (String entity : new String[]{"Client", "RepairRecord", "Order", "Appointment"}) {
            records.clear();
            records.put(entity, Set.of("shared.png"));
            records.put("CpuParts", Set.of("shared.png"));
            assertFalse(images().isPublic("shared.png"), entity);
        }
    }

    @Test
    void aLeftoverFileNoRecordUsesIsNotPublic() {
        assertFalse(images().isPublic("1787763783994_orphan.png"));
        assertFalse(images().isPublic(""));
        assertFalse(images().isPublic(null));
    }

    // ---- The queries are real HQL ------------------------------------------------------------------

    private static List<Class<?>> entities() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        List<Class<?>> out = new ArrayList<>();
        for (var bean : scanner.findCandidateComponents("com.rnpc.inventory.entity")) {
            out.add(Class.forName(bean.getBeanClassName()));
        }
        return out;
    }

    @Test
    void everyQueryIsValidAgainstTheEntities() throws Exception {
        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.MariaDBDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .build();
        MetadataSources sources = new MetadataSources(registry);
        entities().forEach(sources::addAnnotatedClass);

        try (SessionFactory factory = sources.buildMetadata().buildSessionFactory();
             Session session = factory.openSession()) {
            List<String> all = new ArrayList<>(PublicImages.PART_QUERIES);
            all.addAll(PublicImages.PRIVATE_QUERIES);
            for (String query : all) {
                session.createSelectionQuery(query, Long.class).setParameter("name", "x");
            }
            // and the check does bite: a field that does not exist is refused
            assertThrows(Exception.class, () -> session.createSelectionQuery(
                    "select count(p) from CpuParts p where p.noSuchField = :name", Long.class));
        }
    }

    @Test
    void everyEntityThatStoresAnUploadIsInOneOfTheTwoLists() throws Exception {
        String queries = String.join("\n", PublicImages.PART_QUERIES) + "\n"
                + String.join("\n", PublicImages.PRIVATE_QUERIES);
        for (Class<?> entity : entities()) {
            for (var field : entity.getDeclaredFields()) {
                if (field.getName().equals("imageFileName") || field.getName().equals("receiptFileName")) {
                    assertTrue(queries.contains("from " + entity.getSimpleName() + " "),
                            entity.getSimpleName() + "." + field.getName() + " is in neither list");
                }
            }
        }
    }
}
