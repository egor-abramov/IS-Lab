package core.dbcp;

import jakarta.transaction.TransactionManager;
import jakarta.transaction.TransactionSynchronizationRegistry;
import org.apache.commons.dbcp2.managed.BasicManagedDataSource;
import org.postgresql.xa.PGXADataSource;

import javax.naming.Context;
import javax.naming.InitialContext;
import javax.naming.Name;
import javax.naming.spi.ObjectFactory;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Hashtable;
import java.util.Properties;

public class DbcpFactory implements ObjectFactory {
    private static BasicManagedDataSource pool;

    @Override
    public Object getObjectInstance(Object reference, Name name, Context context, Hashtable<?, ?> environment)
            throws Exception {
        return getPool();
    }

    private static synchronized BasicManagedDataSource getPool() throws Exception {
        if (pool != null) {
            return pool;
        }

        Properties config = new Properties();
        try (var input = DbcpFactory.class.getResourceAsStream("/pool.properties")) {
            if (input == null) {
                throw new IllegalStateException("Missing DBCP pool.properties");
            }
            config.load(input);
        }

        var postgres = new PGXADataSource();
        postgres.setUrl(config.getProperty("db.url"));
        postgres.setUser(config.getProperty("db.user"));
        postgres.setPassword(config.getProperty("db.password"));

        var dataSource = new BasicManagedDataSource();
        dataSource.setXaDataSourceInstance(postgres);
        dataSource.setUsername(postgres.getUser());
        dataSource.setPassword(postgres.getPassword());
        var naming = new InitialContext();
        try {
            dataSource.setTransactionManager((TransactionManager) naming.lookup("java:jboss/TransactionManager"));
            dataSource.setTransactionSynchronizationRegistry((TransactionSynchronizationRegistry)
                    naming.lookup("java:jboss/TransactionSynchronizationRegistry"));
        } finally {
            naming.close();
        }
        dataSource.setMaxTotal(10);
        dataSource.setMaxIdle(5);
        dataSource.setMaxWait(Duration.ofSeconds(5));
        dataSource.setValidationQuery("SELECT 1");
        dataSource.setValidationQueryTimeout(Duration.ofSeconds(2));
        dataSource.setTestOnBorrow(true);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                dataSource.close();
            } catch (SQLException e) {
                System.getLogger(DbcpFactory.class.getName()).log(System.Logger.Level.WARNING, "Could not close DBCP", e);
            }
        }, "lab1-dbcp-shutdown"));

        pool = dataSource;
        return pool;
    }
}
