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

    private static final int LEASE_SECONDS = 60;
    private final String ownerId = UUID.randomUUID().toString();

    public record StartResult(long id, boolean created, ImportStatus status) {}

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
    public StartResult start(String objectKey, String idempotencyKey) {
        long userId = currentUser.id();
        ImportOperation operation = repository.findByKey(userId, idempotencyKey);
        boolean created = false;
        if (operation == null) {
            operation = new ImportOperation();
            operation.setUser(currentUser.get());
            operation.setStatus(ImportStatus.IN_PROGRESS);
            operation.setObjectKey(objectKey);
            operation.setOwnerId(ownerId);
            operation.setLockedUntil(repository.now().plusSeconds(LEASE_SECONDS));
            operation.setIdempotencyKey(idempotencyKey);
            created = repository.createIfAbsent(operation);
            operation = repository.findByKey(userId, idempotencyKey);
        }
        return new StartResult(operation.getId(), created, operation.getStatus());
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void renew(long id) {
        ImportOperation operation = repository.lock(id);
        requireOwner(operation, id);
        operation.setLockedUntil(repository.now().plusSeconds(LEASE_SECONDS));
    }

    @Transactional
    public void execute(long id, List<Organization> items, boolean failAfterUpload) {
        organizationRepository.useSerializableIsolation();
        var operation = repository.lock(id);
        requireLease(operation, id, repository.now());

        organizations.load(items);
        if (failAfterUpload) {
            throw new IllegalStateException("failure after MinIO upload");
        }
        operation.setAddedCount(items.size());
        operation.setStatus(ImportStatus.SUCCESS);
        operation.setOwnerId(null);
        operation.setLockedUntil(null);
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean compensate(long id, String objectKey) {
        ImportOperation operation = repository.lock(id);
        if (operation == null || operation.getStatus() == ImportStatus.SUCCESS) {
            return operation != null;
        }
        if (operation.getStatus() == ImportStatus.IN_PROGRESS && !ownerId.equals(operation.getOwnerId())) {
            return false;
        }
        if (operation.getObjectKey() == null) {
            operation.setObjectKey(objectKey);
        }
        cleanup(operation);
        return false;
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void recover(long id) {
        ImportOperation operation = repository.lock(id);
        if (operation == null || operation.getStatus() == ImportStatus.SUCCESS) {
            return;
        }
        if (operation.getStatus() == ImportStatus.IN_PROGRESS
                && operation.getLockedUntil() != null
                && operation.getLockedUntil().isAfter(repository.now())) {
            return;
        }
        cleanup(operation);
    }

    private void requireLease(ImportOperation operation, long id, OffsetDateTime now) {
        requireOwner(operation, id);
        if (operation.getLockedUntil() == null || !operation.getLockedUntil().isAfter(now)) {
            throw new IllegalStateException("Import lease lost: " + id);
        }
    }

    private void requireOwner(ImportOperation operation, long id) {
        if (operation == null || operation.getStatus() != ImportStatus.IN_PROGRESS
                || !ownerId.equals(operation.getOwnerId())) {
            throw new IllegalStateException("Import lease lost: " + id);
        }
    }

    private void cleanup(ImportOperation operation) {
        operation.setStatus(ImportStatus.FAILED);
        operation.setOwnerId(null);
        operation.setLockedUntil(null);
        if (operation.getObjectKey() != null) {
            try {
                files.remove(operation.getObjectKey());
                operation.setObjectKey(null);
            } catch (ServiceUnavailableException e) {
                LOG.log(System.Logger.Level.WARNING, "Could not remove import file for operation " + operation.getId());
            }
        }
    }

    @Transactional
    public List<Long> pendingCleanup() {
        return repository.pendingCleanup();
    }

    @Transactional
    @LogL2Cache
    public String fileKey(long id) {
        ImportOperation operation = repository.find(id);
        if (operation == null || (!currentUser.isAdmin() && !currentUser.id().equals(operation.getUser().getId()))) {
            throw new NotFoundException("файл импорта", id);
        }
        if (operation.getStatus() == ImportStatus.SUCCESS && operation.getObjectKey() != null) {
            return operation.getObjectKey();
        }
        throw new NotFoundException("файл импорта", id);
    }

    @Transactional
    @LogL2Cache
    public ItemsDto<ImportOperationDto> history() {
        var operations = repository.history();
        return new ItemsDto<>(operations.stream()
                .map(ImportOperationDto::from)
                .toList());
    }
}
