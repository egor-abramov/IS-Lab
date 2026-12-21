package core.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import core.model.Organization;
import core.service.exception.InvalidDataException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class OrganizationImportService {
    private static final YAMLMapper YAML_MAPPER = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .build();

    @Inject
    ImportTransactionService transactions;
    @Inject
    ImportFileStorage files;
    @Inject
    SerializationRetry retry;

    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void load(byte[] body, boolean failAfterUpload) {
        String objectKey = "imports/" + UUID.randomUUID() + ".yaml";
        long id = transactions.start(objectKey);
        try {
            parse(body);
            transactions.renew(id);
            files.upload(objectKey, body);

            retry.run(() -> {
                transactions.renew(id);
                transactions.execute(id, parse(body), failAfterUpload);
                return null;
            });
        } catch (RuntimeException e) {
            try {
                if (transactions.compensate(id, objectKey)) {
                    return;
                }
            } catch (RuntimeException recoveryError) {
                e.addSuppressed(recoveryError);
            }
            throw e;
        }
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
