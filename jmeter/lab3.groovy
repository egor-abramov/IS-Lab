import groovy.json.JsonOutput
import groovy.json.JsonSlurper

import java.sql.Driver
import java.sql.SQLException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

def config = new Properties()
new File(props.getProperty('lab3.dbConfig')).withInputStream { config.load(it) }
def jars = new File(props.getProperty('lab3.lib')).listFiles().findAll { it.name.endsWith('.jar') }
def libraries = new URLClassLoader(jars.collect { it.toURI().toURL() } as URL[], ClassLoader.platformClassLoader)
def minio
def docker = { String action, String service ->
    def command = ['docker', 'compose', '-p', 'lab3-jmeter', '--profile', 'lab3', action, service]
    def process = new ProcessBuilder(command).redirectErrorStream(true).start()
    if (!process.waitFor(45, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        throw new AssertionError("Тайм-аут: ${command.join(' ')}")
    }
    assert process.exitValue() == 0 : process.inputStream.getText('UTF-8')
}

def waitUntil = { int seconds, String description, Closure condition ->
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
    while (System.nanoTime() < deadline) {
        if (condition()) return
        Thread.sleep(250)
    }
    throw new AssertionError("Не дождались: ${description}")
}

def request = { String method, String path, String token = null, String body = null, boolean fail = false ->
    def connection = (HttpURLConnection) new URL('http://127.0.0.1:8080/lab1/api' + path).openConnection()
    connection.requestMethod = method
    connection.connectTimeout = 5000
    connection.readTimeout = 90000
    try {
        if (token) connection.setRequestProperty('Authorization', 'Bearer ' + token)
        if (fail) connection.setRequestProperty('X-Import-Demo-Fail', 'true')
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty('Content-Type', path == '/organizations/list' ? 'application/yaml' : 'application/json')
            connection.outputStream.withCloseable { it.write(body.getBytes('UTF-8')) }
        }
        int status = connection.responseCode
        def stream = status < 400 ? connection.inputStream : connection.errorStream
        [status: status, body: stream?.withCloseable { it.getText('UTF-8') } ?: '']
    } finally {
        connection.disconnect()
    }
}

def expect = { response, int status ->
    assert response.status == status : "HTTP ${response.status} вместо ${status}: ${response.body}"
    response.body
}

try {
    Driver driver = libraries.loadClass('org.postgresql.Driver').getDeclaredConstructor().newInstance()
    def credentials = new Properties()
    credentials.setProperty('user', config.getProperty('db.user'))
    credentials.setProperty('password', config.getProperty('db.password'))
    credentials.setProperty('connectTimeout', '3')
    def connect = { driver.connect(config.getProperty('db.url'), credentials) }
    def query = { String sql, Object... args ->
        connect().withCloseable { db ->
            db.prepareStatement(sql).withCloseable { statement ->
                args.eachWithIndex { value, index -> statement.setObject(index + 1, value) }
                statement.executeQuery().withCloseable { rows ->
                    def result = []
                    while (rows.next()) {
                        result.add((1..rows.metaData.columnCount).collect { rows.getObject(it) })
                    }
                    result
                }
            }
        }
    }
    def execute = { String sql ->
        connect().withCloseable { db -> db.createStatement().withCloseable { it.execute(sql) } }
    }
    def databaseReady = {
        try {
            query('select 1') == [[1]]
        } catch (SQLException ignored) {
            false
        }
    }

    String endpoint = System.getenv().getOrDefault('MINIO_ENDPOINT', 'http://127.0.0.1:9000')
    String bucket = System.getenv().getOrDefault('MINIO_BUCKET', 'lab1-imports')
    minio = libraries.loadClass('io.minio.MinioClient').builder().endpoint(endpoint).credentials(
            System.getenv().getOrDefault('MINIO_ACCESS_KEY', 'lab1minio'),
            System.getenv().getOrDefault('MINIO_SECRET_KEY', 'lab1minio-dev')).build()
    def storageReady = {
        def connection = (HttpURLConnection) new URL(endpoint + '/minio/health/live').openConnection()
        connection.connectTimeout = 1000
        connection.readTimeout = 1000
        try {
            connection.responseCode == 200
        } catch (IOException ignored) {
            false
        } finally {
            connection.disconnect()
        }
    }
    def hasFile = { String key ->
        assert key : 'У операции импорта отсутствует ключ MinIO'
        def args = libraries.loadClass('io.minio.StatObjectArgs').builder().bucket(bucket).object(key).build()
        try {
            minio.statObject(args)
            true
        } catch (Exception error) {
            if (error.class.name == 'io.minio.errors.ErrorResponseException' &&
                    error.errorResponse().code() in ['NoSuchKey', 'NoSuchBucket']) return false
            throw error
        }
    }
    def fileKeys = {
        def exists = libraries.loadClass('io.minio.BucketExistsArgs').builder().bucket(bucket).build()
        if (!minio.bucketExists(exists)) return [] as Set
        def args = libraries.loadClass('io.minio.ListObjectsArgs').builder().bucket(bucket).recursive(true).build()
        minio.listObjects(args).collect { it.get().objectName() } as Set
    }

    String run = 'lab3_' + UUID.randomUUID().toString().replace('-', '').take(12)
    def login = { String username, String password ->
        def body = JsonOutput.toJson([login: username, password: password])
        new JsonSlurper().parseText(expect(request('POST', '/auth/login', null, body), 200)).token
    }
    def register = { String suffix ->
        String username = run + suffix
        String password = 'jmeterLab3Password'
        expect(request('POST', '/auth/register', null, JsonOutput.toJson([login: username, password: password])), 201)
        [name: username, token: login(username, password)]
    }
    def operation = { String username ->
        def rows = query('''
                select o.id, o.status, o.object_key, o.added_count
                from import_operation o join app_user u on u.id = o.user_id
                where u.login = ? order by o.id desc limit 1
                ''', username)
        rows ? [id: rows[0][0], status: rows[0][1], key: rows[0][2], count: rows[0][3]] : null
    }
    int y = new Random().nextInt(Integer.MAX_VALUE - 10)
    def yaml = { int index -> """
        - name: ${run}
          coordinates: {x: 421, y: ${y + index}}
          employeesCount: 10
          postalAddress: {street: ${run}_${index}}
        """.stripIndent() }
    def verifyFailed = { user, result, int index ->
        assert result?.status == 'FAILED' && result.count == null : result
        def history = new JsonSlurper().parseText(expect(request('GET', '/imports', user.token), 200)).items
        def entry = history.find { it.id == result.id }
        assert entry?.fileAvailable == false && entry?.downloadable == false
        expect(request('GET', "/imports/${result.id}/file", user.token), 404)
        assert query('select count(*) from coordinates where x = 421 and y = ?', y + index) == [[0L]]
        assert query('select count(*) from address where street = ?', "${run}_${index}".toString()) == [[0L]]
    }
    def organizationCount = { -> query('select count(*) from organization where name = ?', run)[0][0] }

    switch (Parameters) {
        case 'parallel':
            def previousFiles = fileKeys()
            def users = [register('_a'), register('_b')]
            def workers = Executors.newFixedThreadPool(2)
            def ready = new CountDownLatch(2)
            def responses
            try {
                def requests = (0..1).collect { int index ->
                    workers.submit({ ->
                        ready.countDown()
                        assert ready.await(10, TimeUnit.SECONDS)
                        request('POST', '/organizations/list', users[index].token, yaml(index))
                    } as Callable)
                }
                responses = requests.collect { it.get(90, TimeUnit.SECONDS) }
            } finally {
                workers.shutdownNow()
            }
            assert responses*.status.sort() == [201, 409] : responses
            int winner = responses.findIndexOf { it.status == 201 }
            int loser = 1 - winner
            def success = operation(users[winner].name)
            def failure = operation(users[loser].name)
            assert organizationCount() == 1L
            assert success?.status == 'SUCCESS' && success.count == 1 : success
            assert hasFile(success.key)
            assert expect(request('GET', "/imports/${success.id}/file", users[winner].token), 200) == yaml(winner)
            expect(request('GET', "/imports/${success.id}/file", users[loser].token), 404)
            verifyFailed(users[loser], failure, loser)
            expect(request('GET', "/imports/${failure.id}/file", users[winner].token), 404)
            assert failure.key == null
            assert (fileKeys() - previousFiles) == ([success.key] as Set)
            SampleResult.setResponseMessage('HTTP 201/409, одна организация и исходный YAML победителя')
            break

        case 'exception':
            def previousFiles = fileKeys()
            String username = config.getProperty('admin.login', 'admin').trim()
            def user = [token: login(username, config.getProperty('admin.password', 'admin12345'))]
            long previousId = operation(username)?.id ?: 0L
            expect(request('POST', '/organizations/list', user.token, yaml(0), true), 500)
            def failure = operation(username)
            assert failure?.id > previousId
            verifyFailed(user, failure, 0)
            assert organizationCount() == 0L
            assert failure.key == null
            assert (fileKeys() - previousFiles).isEmpty()
            SampleResult.setResponseMessage('HTTP 500, вставки откатились, объект MinIO удалён, YAML недоступен')
            break

        case 'minio':
            def user = register('_minio')
            def failure
            try {
                docker('stop', 'minio')
                assert !storageReady()
                assert databaseReady()
                expect(request('POST', '/organizations/list', user.token, yaml(0)), 503)
                failure = operation(user.name)
                verifyFailed(user, failure, 0)
                assert organizationCount() == 0L
            } finally {
                docker('start', 'minio')
                waitUntil(30, 'запуск MinIO', storageReady)
            }
            assert !hasFile(failure.key)
            SampleResult.setResponseMessage('HTTP 503, вставки откатились, YAML недоступен')
            break

        case 'postgres':
            def user = register('_pg')
            long userId = query('select id from app_user where login = ?', user.name)[0][0]
            String trigger = run + '_pause_commit'
            int lock = y + 1
            def worker = Executors.newSingleThreadExecutor()
            def pending
            try {
                execute("""create function ${trigger}() returns trigger language plpgsql as \$\$
                    begin
                        if new.user_id = ${userId} and new.status = 'SUCCESS' then
                            perform pg_advisory_xact_lock(${lock}::bigint);
                        end if;
                        return new;
                    end \$\$""")
                execute("create trigger ${trigger} before update on import_operation for each row execute function ${trigger}()")
                connect().withCloseable { gate ->
                    gate.createStatement().withCloseable { it.execute("select pg_advisory_lock(${lock}::bigint)") }
                    def response = worker.submit({ -> request('POST', '/organizations/list', user.token, yaml(0)) } as Callable)
                    waitUntil(25, 'импорт ждёт коммита после записи в MinIO') {
                        assert !response.done : response.get()
                        query('''select count(*) from pg_locks where locktype = 'advisory'
                                and classid = 0 and objid = cast(? as oid) and objsubid = 1 and not granted''', lock) == [[1L]]
                    }
                    pending = operation(user.name)
                    assert pending?.status == 'IN_PROGRESS' && hasFile(pending.key) : pending
                    docker('kill', 'postgres-lab3')
                    assert !databaseReady()
                    assert hasFile(pending.key)
                    expect(response.get(60, TimeUnit.SECONDS), 500)
                }
            } finally {
                worker.shutdownNow()
                docker('start', 'postgres-lab3')
                waitUntil(30, 'запуск PostgreSQL', databaseReady)
                execute("drop trigger if exists ${trigger} on import_operation")
                execute("drop function if exists ${trigger}()")
            }
            waitUntil(100, 'фоновая компенсация импорта') {
                def result = operation(user.name)
                result?.status == 'FAILED' && result.key == null && !hasFile(pending.key)
            }
            verifyFailed(user, operation(user.name), 0)
            assert organizationCount() == 0L
            SampleResult.setResponseMessage('HTTP 500, после запуска БД объект MinIO удалён, YAML недоступен')
            break

        default:
            throw new IllegalArgumentException("Неизвестный сценарий: ${Parameters}")
    }
    SampleResult.setResponseCode('200')
    SampleResult.setSuccessful(true)
} catch (Throwable error) {
    SampleResult.setResponseCode('500')
    SampleResult.setSuccessful(false)
    SampleResult.setResponseMessage(error.toString())
    def trace = new StringWriter()
    error.printStackTrace(new PrintWriter(trace))
    SampleResult.setResponseData(trace.toString(), 'UTF-8')
} finally {
    try {
        minio?.close()
    } finally {
        libraries.close()
    }
}
