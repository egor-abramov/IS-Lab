package core.service;

import core.model.ImportStatus;
import core.model.Organization;
import core.repository.ImportOperationRepository;
import core.repository.OrganizationRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
public class ImportTransaction {
    @Inject
    OrganizationRepository organizationRepository;
    @Inject
    ImportOperationRepository imports;
    @Inject
    OrganizationService organizations;
    @Inject
    ImportFileStorage files;

    @Transactional
    public void run(long id, List<Organization> items, byte[] body, boolean failAfterUpload) {
        organizationRepository.useSerializableIsolation();
        var operation = imports.lock(id);
        if (operation == null || operation.getStatus() != ImportStatus.IN_PROGRESS) {
            throw new IllegalStateException("Import is not in progress: " + id);
        }

        organizations.load(items);
        files.upload(operation.getObjectKey(), body);
        if (failAfterUpload) {
            throw new IllegalStateException("Demo: failure after MinIO upload");
        }
        operation.setAddedCount(items.size());
        operation.setStatus(ImportStatus.SUCCESS);
        imports.removeInput(id);
    }
}
