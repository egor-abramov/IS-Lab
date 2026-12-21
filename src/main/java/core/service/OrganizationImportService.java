package core.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import core.model.Organization;
import core.service.exception.InvalidDataException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@ApplicationScoped
public class OrganizationImportService {
    private static final YAMLMapper YAML_MAPPER = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .build();
    private final Set<Long> activeImports = Collections.synchronizedSet(new HashSet<>());

    @Inject
    ImportTransactionService transactions;
    @Inject
    SerializationRetry retry;

    public void load(byte[] body, boolean failAfterUpload) {
        long id;
        synchronized (activeImports) {
            id = transactions.start();
            activeImports.add(id);
        }
        try {
            retry.run(() -> {
                transactions.execute(id, parse(body), body, failAfterUpload);
                return null;
            });
        } catch (RuntimeException e) {
            try {
                if (transactions.compensate(id)) {
                    return;
                }
            } catch (RuntimeException recoveryError) {
                e.addSuppressed(recoveryError);
            }
            throw e;
        } finally {
            activeImports.remove(id);
        }
    }

    public boolean isActive(long id) {
        return activeImports.contains(id);
    }

    private List<Organization> parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw new InvalidDataException("YAML-файл не должен быть пустым");
        }
        List<Organization> items;
        try {
            items = YAML_MAPPER.readValue(body, new TypeReference<>() {});
        } catch (IOException e) {
            throw new InvalidDataException("некорректный YAML: ожидается список организаций с корректными типами полей");
        }
        if (items == null || items.isEmpty()) {
            throw new InvalidDataException("список организаций не должен быть пустым");
        }
        return items;
    }
}
