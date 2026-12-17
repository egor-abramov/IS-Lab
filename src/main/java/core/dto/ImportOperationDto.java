package core.dto;

import core.model.ImportOperation;
import core.model.ImportStatus;

public record ImportOperationDto(Long id, ImportStatus status, String user, Integer addedCount, boolean fileAvailable) {
    public boolean isDownloadable() {
        return fileAvailable;
    }

    public static ImportOperationDto from(ImportOperation operation, boolean failedInputAvailable) {
        boolean fileAvailable = switch (operation.getStatus()) {
            case SUCCESS -> operation.getObjectKey() != null;
            case FAILED -> failedInputAvailable;
            case IN_PROGRESS -> false;
        };
        return new ImportOperationDto(operation.getId(), operation.getStatus(),
                operation.getUser().getLogin(), operation.getAddedCount(), fileAvailable);
    }
}
