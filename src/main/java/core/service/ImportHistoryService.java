package core.service;

import core.cache.LogL2Cache;
import core.dto.ImportOperationDto;
import core.dto.ItemsDto;
import core.model.ImportOperation;
import core.model.ImportStatus;
import core.repository.ImportOperationRepository;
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
public class ImportHistoryService {
    private static final System.Logger LOG = System.getLogger(ImportHistoryService.class.getName());

    @Inject
    ImportOperationRepository repository;
    @Inject
    ImportFileStorage files;
    @Inject
    CurrentUser currentUser;

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public long start() {
        ImportOperation operation = new ImportOperation();
        operation.setUser(currentUser.get());
        operation.setStatus(ImportStatus.IN_PROGRESS);
        operation.setObjectKey("imports/" + UUID.randomUUID() + ".yaml");
        repository.create(operation);
        return operation.getId();
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean resolveFailure(long id, boolean scheduled) {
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
    public String fileKey(long id) {
        ImportOperation operation = repository.find(id);
        if (operation == null || operation.getStatus() != ImportStatus.SUCCESS
                || operation.getObjectKey() == null
                || (!currentUser.isAdmin() && !currentUser.id().equals(operation.getUser().getId()))) {
            throw new NotFoundException("файл импорта", id);
        }
        return operation.getObjectKey();
    }

    private OffsetDateTime cleanupCutoff() {
        return OffsetDateTime.now().minusMinutes(1);
    }

    @Transactional
    @LogL2Cache
    public ItemsDto<ImportOperationDto> history() {
        return new ItemsDto<>(repository.history().stream().map(ImportOperationDto::from).toList());
    }
}
