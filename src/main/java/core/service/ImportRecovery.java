package core.service;

import jakarta.ejb.Schedule;
import jakarta.ejb.Singleton;
import jakarta.ejb.TransactionAttribute;
import jakarta.ejb.TransactionAttributeType;
import jakarta.inject.Inject;

@Singleton
@TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
public class ImportRecovery {
    private static final System.Logger LOG = System.getLogger(ImportRecovery.class.getName());

    @Inject
    ImportTransactionService transactions;

    @Schedule(hour = "*", minute = "*", second = "*/20", persistent = false)
    public void retryCleanup() {
        try {
            for (Long id : transactions.pendingCleanup()) {
                transactions.compensate(id, true);
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Import cleanup will retry", e);
        }
    }
}
