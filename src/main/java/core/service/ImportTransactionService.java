package core.service;

import core.cache.LogL2Cache;
import core.dto.ImportOperationDto;
import core.dto.ItemsDto;
import core.model.ImportOperation;
import core.model.ImportStatus;
import core.model.Organization;
import core.repository.ImportOperationRepository;
import core.repository.OrganizationRepository;
import core.security.CurrentUser;
import core.service.exception.NotFoundException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.ServiceUnavailableException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class ImportTransactionService {
    private static final System.Logger LOG = System.getLogger(ImportTransactionService.class.getName());

    @Inject
    ImportOperationRepository repository;
    @Inject
    OrganizationRepository organizationRepository;
    @Inject
    OrganizationService organizations;
    @Inject
    ImportFileStorage files;
    @Inject
    CurrentUser currentUser;

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public long start(byte[] body) {
        ImportOperation operation = new ImportOperation();
        operation.setUser(currentUser.get());
        operation.setStatus(ImportStatus.IN_PROGRESS);
        operation.setObjectKey("imports/" + UUID.randomUUID() + ".yaml");
        repository.create(operation, body);
        return operation.getId();
    }

    @Transactional
    public void execute(long id, List<Organization> items, byte[] body, boolean failAfterUpload) {
        organizationRepository.useSerializableIsolation();
        var operation = repository.lock(id);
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
        repository.removeInput(id);
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean compensate(long id, boolean scheduled) {
        ImportOperation operation = repository.lock(id);
        if (operation == null || operation.getStatus() == ImportStatus.SUCCESS) {
            return operation != null;
        }
        if (scheduled && !operation.getStartedAt().isBefore(cleanupCutoff())) {
            return false;
        }
        operation.setStatus(ImportStatus.FAILED);
        if (operation.getObjectKey() != null) {
            try {
                files.remove(operation.getObjectKey());
                if (scheduled) {
                    operation.setObjectKey(null);
                }
            } catch (ServiceUnavailableException e) {
                LOG.log(System.Logger.Level.WARNING, "Could not remove import file for operation " + id);
            }
        }
        return false;
    }

    @Transactional
    public List<Long> pendingCleanup() {
        return repository.pendingCleanup(cleanupCutoff());
    }

    @Transactional
    @LogL2Cache
    public ImportFile file(long id) {
        ImportOperation operation = repository.find(id);
        if (operation == null || (!currentUser.isAdmin() && !currentUser.id().equals(operation.getUser().getId()))) {
            throw new NotFoundException("файл импорта", id);
        }
        if (operation.getStatus() == ImportStatus.SUCCESS && operation.getObjectKey() != null) {
            return new ImportFile(operation.getObjectKey(), null);
        }
        if (operation.getStatus() == ImportStatus.FAILED) {
            byte[] input = repository.findInput(id);
            if (input != null) {
                return new ImportFile(null, input);
            }
        }
        throw new NotFoundException("файл импорта", id);
    }

    private OffsetDateTime cleanupCutoff() {
        return OffsetDateTime.now().minusMinutes(1);
    }

    @Transactional
    @LogL2Cache
    public ItemsDto<ImportOperationDto> history() {
        var operations = repository.history();
        var failedInputs = repository.failedInputIds();
        return new ItemsDto<>(operations.stream()
                .map(operation -> ImportOperationDto.from(operation, failedInputs.contains(operation.getId())))
                .toList());
    }

    public record ImportFile(String objectKey, byte[] input) {}
}
