"""Windows local stack. Runtime files belong outside the checkout."""
import ctypes
from ctypes import wintypes
import json
import msvcrt
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import sys
import time

REPO = Path(__file__).resolve().parents[2]
BACKEND = REPO / 'continew-admin'
UI = REPO / 'continew-admin-ui'
CONFIG = Path(os.environ.get('TRAINING_TEAM_CONFIG', REPO.parent / 'local-runtime/team.json')).resolve()
SITE = 'http://127.0.0.1:29881'
PORTS = {'source': 26306, 'replica': 26307, 'redis': 29379, 'rabbit': 27172,
         'neo4j': 28474, 'face': 29100, 'api': 29380, 'worker': 29382,
         'secondary': 29381, 'nginx': 29881}
EXTRA = (27182, 28687, 29383, 29880)
HIDDEN = subprocess.CREATE_NO_WINDOW


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def save(path, data):
    temp = path.with_suffix('.tmp')
    temp.write_text(json.dumps(data, indent=2), encoding='utf-8')
    temp.replace(path)


def configure():
    global home, paths, state, env, pymysql, http
    require(REPO not in CONFIG.parents, '请将本机配置放在仓库外')
    if not CONFIG.exists():
        CONFIG.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(Path(__file__).with_name('team.example.json'), CONFIG)
        raise RuntimeError(f'已创建本机配置，请核对路径后重新运行：{CONFIG}')
    paths = {k: Path(os.path.expandvars(v)).resolve() for k, v in read(CONFIG).items() if v}
    home = paths['runtime']
    require(REPO != home and REPO not in home.parents, '运行目录必须在仓库外')
    if Path(sys.executable).resolve() != paths['python']:
        require(paths['python'].is_file(), '请检查 team.json 的 python 路径')
        raise SystemExit(subprocess.call([str(paths['python']), '-X', 'utf8', '-u', __file__, *sys.argv[1:]]))
    import pymysql
    import requests
    http = requests.Session()
    http.trust_env = False
    home.mkdir(parents=True, exist_ok=True)
    state = home / 'processes.json'
    env = dict(os.environ, JAVA_HOME=str(paths['jdk']), NO_PROXY='localhost,127.0.0.1',
               PATH=str(paths['jdk'] / 'bin') + os.pathsep + os.environ['PATH'])


def runtime():
    global keys
    marker = home / 'checkout.json'
    if not marker.exists():
        require(all(f.name == 'launcher.lock' for f in home.iterdir()),
                '首次启动需要独立空目录，请检查 runtime')
        save(marker, str(REPO))
    require(Path(read(marker)) == REPO, '此运行目录归属另一工作副本，请单独配置 runtime')
    keyfile = home / 'keys.json'
    if not keyfile.exists():
        require(not (home / 'source').exists(), '缺少原有 keys.json，请先恢复备份')
        save(keyfile, {k: secrets.token_hex(20) for k in
                       ('root', 'writer', 'reader', 'sync', 'redis', 'worker', 'broker', 'neo4j', 'face')})
    keys = read(keyfile)


def listening(port):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=0.25):
            return True
    except OSError:
        return False


def birth(pid):
    # PID reuse after reboot must never turn stop into a kill of an unrelated process.
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel.OpenProcess.restype = wintypes.HANDLE
    handle = kernel.OpenProcess(0x1000, False, pid)
    if not handle:
        return None
    try:
        times = [wintypes.FILETIME() for _ in range(4)]
        if kernel.GetProcessTimes(wintypes.HANDLE(handle), *(ctypes.byref(t) for t in times)):
            return times[0].dwHighDateTime << 32 | times[0].dwLowDateTime
    finally:
        kernel.CloseHandle(wintypes.HANDLE(handle))


def live():
    rows = read(state) if state.exists() else {}
    return {k: v for k, v in rows.items() if v['created'] and birth(v['pid']) == v['created']}


def wait(name, probe, seconds=120, child=None):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        if child and child.poll() is not None:
            break
        try:
            if probe():
                return
        except Exception:
            pass
        time.sleep(1)
    raise RuntimeError(f'{name} 未就绪，请看 {home / "logs"}')


def spawn(name, args, extra=None, cwd=None):
    require(not listening(PORTS.get(name, 11434)), f'{name} 端口已被占用')
    print('启动', name)
    with (home / 'logs' / (name + '.log')).open('ab') as log:
        child = subprocess.Popen([str(x) for x in args], cwd=cwd or home, env={**env, **(extra or {})},
                                 stdout=log, stderr=log, stdin=subprocess.DEVNULL, creationflags=HIDDEN)
    pid = child.pid
    created = birth(pid)
    require(created, f'{name} 启动失败')
    save(state, {**live(), name: {'pid': pid, 'created': created}})
    wait(name, lambda: listening(PORTS.get(name, 11434)), child=child)
    return child


def sql(name, statement, args=None):
    with pymysql.connect(host='127.0.0.1', port=PORTS[name], user='root', password=keys['root'],
                         autocommit=True, connect_timeout=5, read_timeout=15,
                         cursorclass=pymysql.cursors.DictCursor) as conn, conn.cursor() as cursor:
        cursor.execute(statement, args)
        return cursor.fetchall()


def database(name):
    data = home / name
    data.mkdir(exist_ok=True)
    binary = paths['mysql']
    port = PORTS[name]
    args = [binary, '--no-defaults', f'--basedir={binary.parents[1]}', f'--datadir={data}', '--console']
    if not (data / 'mysql').exists():
        with (home / 'logs' / (name + '-init.log')).open('wb') as log:
            subprocess.run([*args, '--initialize-insecure'], stdout=log, stderr=log, check=True)
    init = home / (name + '-init.sql')
    if not (data / 'initialized.flag').exists():
        init.write_text("SET SESSION sql_log_bin=0;\nALTER USER 'root'@'localhost' IDENTIFIED BY '"
                        + keys['root'] + "';\n", encoding='ascii')
        args.append(f'--init-file={init.as_posix()}')
    args += [f'--server-id={port}', '--gtid-mode=ON', '--enforce-gtid-consistency=ON',
             '--log-bin=mysql-bin', '--innodb-buffer-pool-size=96M', '--bind-address=127.0.0.1',
             '--mysqlx=OFF', f'--port={port}']
    if name == 'replica' and (data / 'initialized.flag').exists():
        args.append('--super-read-only=ON')
    spawn(name, args)
    wait(name, lambda: sql(name, 'SELECT 1'), 20)
    (data / 'initialized.flag').touch()
    init.unlink(missing_ok=True)


def replicated():
    rows = sql('replica', 'SHOW REPLICA STATUS')
    return bool(rows and rows[0]['Replica_IO_Running'] == rows[0]['Replica_SQL_Running'] == 'Yes'
                and sql('replica', 'SELECT @@GLOBAL.super_read_only AS ro')[0]['ro'])


def start_data():
    for name in ('source', 'replica'):
        database(name)
    sql('replica', 'SET GLOBAL super_read_only=ON')
    for name in ('writer', 'reader', 'sync'):
        sql('source', "CREATE USER IF NOT EXISTS %s@'127.0.0.1' IDENTIFIED BY %s", (name, keys[name][:32] if name == 'sync' else keys[name]))
    sql('source', "GRANT REPLICATION SLAVE ON *.* TO 'sync'@'127.0.0.1'")
    if not sql('replica', 'SHOW REPLICA STATUS'):
        sql('source', "ALTER USER 'sync'@'127.0.0.1' IDENTIFIED BY %s", (keys['sync'][:32],))
        sql('replica', "CHANGE REPLICATION SOURCE TO SOURCE_HOST='127.0.0.1',SOURCE_PORT=26306,"
            "SOURCE_USER='sync',SOURCE_PASSWORD=%s,SOURCE_AUTO_POSITION=1,GET_SOURCE_PUBLIC_KEY=1",
            (keys['sync'][:32],))
        sql('replica', 'START REPLICA')
    sql('source', 'CREATE DATABASE IF NOT EXISTS continew_admin CHARACTER SET utf8mb4')
    sql('source', "GRANT ALL ON continew_admin.* TO 'writer'@'127.0.0.1'")
    wait('MySQL 复制', replicated, 30)
    config = home / 'redis.conf'
    config.write_text('port 29379\nbind 127.0.0.1\nrequirepass ' + keys['redis']
                      + '\nsave ""\nappendonly no\n', encoding='ascii')
    spawn('redis', [paths['redis'], config.name])


def start_broker():
    (home / 'rabbitmq.conf').write_text('listeners.tcp.1 = 127.0.0.1:27172\n', encoding='ascii')
    spawn('rabbit', [paths['rabbit']], dict(
        ERLANG_HOME=str(paths['erlang']), RABBITMQ_BASE=str(home / 'rabbit'),
        RABBITMQ_NODENAME='continew_team@localhost', RABBITMQ_DIST_PORT='27182',
        ERL_EPMD_PORT='25869', RABBITMQ_CONFIG_FILE=str(home / 'rabbitmq.conf'),
        RABBITMQ_DEFAULT_USER='training', RABBITMQ_DEFAULT_PASS=keys['broker'],
        RABBITMQ_SERVER_ADDITIONAL_ERL_ARGS='+S 2:2 -setcookie ' + keys['broker']))


def start_graph():
    neo = home / 'neo4j'
    for folder in ('bin', 'lib', 'conf', 'licenses'):
        if not (neo / folder).exists():
            shutil.copytree(paths['neo4j'] / folder, neo / folder)
    (neo / 'import').mkdir(exist_ok=True)
    (neo / 'conf/neo4j.conf').write_text(
        'server.default_listen_address=127.0.0.1\nserver.http.listen_address=127.0.0.1:28474\n'
        'server.bolt.listen_address=127.0.0.1:28687\nserver.memory.heap.initial_size=192m\n'
        'server.memory.heap.max_size=512m\nserver.memory.pagecache.size=128m\n', encoding='ascii')
    neo_env = dict(NEO4J_HOME=str(neo), NEO4J_CONF=str(neo / 'conf'))
    if not (neo / 'data/dbms/auth.ini').exists() and not (neo / 'data/databases/system').exists():
        code = subprocess.call([str(neo / 'bin/neo4j-admin.bat'), 'dbms', 'set-initial-password', keys['neo4j']],
                               cwd=neo, env={**env, **neo_env}, creationflags=HIDDEN)
        require(code == 0, 'Neo4j 初始化失败')
    spawn('neo4j', [neo / 'bin/neo4j.bat', 'console'], neo_env, neo)
    def constraint():
        result = http.post('http://127.0.0.1:28474/db/neo4j/tx/commit', timeout=8,
                           auth=('neo4j', keys['neo4j']), json={'statements': [{'statement':
                           'CREATE CONSTRAINT training_entity_key IF NOT EXISTS FOR (n:TrainingEntity) '
                           'REQUIRE (n.documentId,n.version,n.id) IS UNIQUE'}]})
        return result.ok and not result.json()['errors']
    wait('Neo4j', constraint, 45)


def start_models():
    if not listening(11434):
        spawn('ollama', [paths['ollama'], 'serve'], dict(OLLAMA_MODELS=str(paths['models']),
                                                       OLLAMA_HOST='127.0.0.1:11434'))
    tags = http.get('http://127.0.0.1:11434/api/tags', timeout=8).json()['models']
    missing = {'nomic-embed-text:latest', 'qwen2.5:3b'} - {v['name'] for v in tags}
    require(not missing, f'Ollama 缺少模型 {missing}')
    if 'face' in paths:
        dest = home / 'face/models/buffalo_l'
        dest.mkdir(parents=True, exist_ok=True)
        for name in ('det_10g.onnx', 'w600k_r50.onnx', '1k3d68.onnx'):
            if not (dest / name).exists():
                shutil.copy2(paths['face'] / 'models/buffalo_l' / name, dest / name)
        spawn('face', [paths['face'] / 'venv/Scripts/python.exe', '-m', 'uvicorn', 'ciao_server:app',
                       '--host', '127.0.0.1', '--port', '29100', '--no-access-log'],
              dict(TRAINING_FACE_HOME=str(home / 'face'), FACE_SERVICE_API_KEY=keys['face'],
                   OMP_NUM_THREADS='2'), BACKEND / 'training-face')
        wait('face', lambda: http.get('http://127.0.0.1:29100/health', timeout=3).json()['ready'])


def java_service(name):
    port = PORTS[name]
    args = [paths['jdk'] / 'bin/java.exe', '-Xmx600m', '-Dfile.encoding=UTF-8',
            '-Djava.rmi.server.hostname=127.0.0.1', '-Dp6spy.config.filter=true',
            '-Dp6spy.config.exclude=training_document,training_rag_job', '-jar', home / 'team.jar']
    options = dict(DB_HOST='127.0.0.1', DB_PORT='26306', DB_NAME='continew_admin',
                   DB_USER='writer', DB_PWD=keys['writer'], TRAINING_RAG_SERVICE_KEY=keys['worker'],
                   TRAINING_RAG_BROKER_URI=f"amqp://training:{keys['broker']}@127.0.0.1:27172/%2F",
                   TRAINING_RAG_QUEUE='continew.team.rag', TRAINING_RAG_OLLAMA_URL='http://127.0.0.1:11434')
    if name == 'worker':
        args.append('--training-rag-worker')
        options.update(TRAINING_RAG_DB_URL='jdbc:mysql://127.0.0.1:26306/continew_admin?allowPublicKeyRetrieval=true',
                       TRAINING_RAG_BIND='127.0.0.1', TRAINING_RAG_PORT=str(port), TRAINING_RAG_RMI_PORT='29383',
                       TRAINING_RAG_HOME=str(home / 'rag'), TRAINING_RAG_PYTHON=sys.executable,
                       TRAINING_RAG_WORKER=str(BACKEND / 'training-rag/worker.py'))
    else:
        args.append(f'--server.port={port}')
        options.update(SERVER_ADDRESS='127.0.0.1', APPLICATION_URL=SITE, PROFILES_ACTIVE='dev',
                       CONTINEWSTARTER_REFRESHTOKEN_COOKIEALLOWEDORIGINS=SITE,
                       CONTINEWSTARTER_REFRESHTOKEN_COOKIEINSECUREALLOWED='true',
                       REDIS_HOST='127.0.0.1', REDIS_PORT='29379', REDIS_DB='0', REDIS_PWD=keys['redis'],
                       TRAINING_READ_REPLICA_URL='jdbc:mysql://127.0.0.1:26307/continew_admin?sslMode=REQUIRED',
                       TRAINING_READ_REPLICA_USERNAME='reader', TRAINING_READ_REPLICA_PASSWORD=keys['reader'],
                       TRAINING_RAG_ASYNC='true', TRAINING_RAG_HOME='', TRAINING_RAG_SERVICE_URL='http://127.0.0.1:29382',
                       TRAINING_GRAPH_HOME=str(home / 'graph'), TRAINING_GRAPH_PYTHON=sys.executable,
                       TRAINING_GRAPH_WORKER=str(BACKEND / 'training-graph/worker.py'),
                       NEO4J_HTTP_URL='http://127.0.0.1:28474', NEO4J_USER='neo4j', NEO4J_PASSWORD=keys['neo4j'],
                       TRAINING_FACE_HOME='', TRAINING_FACE_SERVICE_URL='', TRAINING_FACE_WORKER='')
        if 'face' in paths:
            options.update(TRAINING_FACE_HOME=str(home / 'face'), TRAINING_FACE_SERVICE_URL='http://127.0.0.1:29100',
                           FACE_SERVICE_API_KEY=keys['face'])
    child = spawn(name, args, options)
    wait(name, lambda: ready(name), child=child)


def nginx_args():
    return [str(paths['nginx']), '-p', home.as_posix() + '/', '-c', str(home / 'team-nginx.conf')]


def gateway():
    template = (REPO / 'deploy/nginx/nginx.conf').read_text(encoding='utf-8')
    template = re.sub(r'^ +resolver .*\n', '', template, flags=re.M)
    for original, new in [('worker_processes auto;', 'worker_processes 1;'),
                          ('server training-api:8000 resolve', 'server 127.0.0.1:29380'),
                          ('server training-api-secondary:8000 resolve', 'server 127.0.0.1:29381'),
                          ('listen 8080;', 'listen 127.0.0.1:29880;'),
                          ('listen 8081;', 'listen 127.0.0.1:29881;'),
                          ('root training-ui;', f'root "{(UI / "dist").as_posix()}";')]:
        require(original in template, '请同步 Nginx 模板 ' + original)
        template = template.replace(original, new)
    (home / 'team-nginx.conf').write_text(template, encoding='utf-8')
    subprocess.run([*nginx_args(), '-t'], check=True, cwd=home, creationflags=HIDDEN)
    spawn('nginx', [*nginx_args(), '-g', 'daemon off;'])


def ready(name):
    if name == 'worker':
        response = http.get('http://127.0.0.1:29382/services/training-rag.wsdl',
                            headers={'X-Training-Rag-Key': keys['worker']}, timeout=5)
        return response.ok and 'GetIndexJob' in response.text and listening(29383)
    if name in ('api', 'secondary'):
        return http.get(f'http://127.0.0.1:{PORTS[name]}/captcha/image', timeout=5).json()['success']
    if name == 'nginx':
        return http.get(SITE, timeout=5).ok and http.get(SITE + '/api/captcha/image', timeout=5).json()['success']
    if name == 'replica':
        return replicated()
    if name == 'face':
        return http.get('http://127.0.0.1:29100/health', timeout=4).json()['ready']
    return listening(PORTS[name])


JAR = BACKEND / 'continew-server/target/continew-admin.jar'


def build():
    require(not live(), '构建前请先停止这套实例')
    subprocess.run([str(BACKEND / 'mvnw.cmd'), '-pl', ':continew-server', '-am', 'verify',
                    '-Pfat-jar', '-Dmaven.jar.forceCreation=true'], cwd=BACKEND, env=env, check=True)
    pnpm = shutil.which('pnpm.cmd')
    require(pnpm, '请安装 pnpm')
    if not (UI / 'node_modules').exists():
        subprocess.run([pnpm, 'install', '--frozen-lockfile'], cwd=UI, check=True)
    for task in ('lint', 'typecheck', 'build'):
        subprocess.run([pnpm, '--config.verify-deps-before-run=false', 'run', task], cwd=UI, check=True)


def components():
    return [name for name in PORTS if name != 'face' or 'face' in paths]


def status():
    running = live()
    ok = True
    for name in components():
        try:
            healthy = name in running and ready(name)
        except Exception:
            healthy = False
        print(name, PORTS[name], 'OK' if healthy else '未就绪', running.get(name, {}).get('pid', ''))
        ok &= healthy
    ok &= listening(11434)
    print('Ollama 11434', '本套启动' if 'ollama' in running else '复用' if listening(11434) else '未启动')
    if ok:
        print('Ready:', SITE)
    return ok


def stop(names):
    for name in reversed(names):
        row = live().get(name)
        if not row:
            continue
        print('停止', name)
        if name in ('source', 'replica'):
            sql(name, 'SHUTDOWN')
        elif name == 'nginx':
            subprocess.run([*nginx_args(), '-s', 'quit'], cwd=home, check=True, creationflags=HIDDEN)
        elif name == 'redis':
            subprocess.run([str(paths['redis'].with_name('redis-cli.exe')), '-p', '29379', 'SHUTDOWN', 'NOSAVE'],
                           env={**env, 'REDISCLI_AUTH': keys['redis']}, check=True, creationflags=HIDDEN)
        elif name == 'rabbit':
            ctl = paths['rabbit'].with_name('rabbitmqctl.bat')
            ctl_env = dict(env, ERLANG_HOME=str(paths['erlang']), ERL_EPMD_PORT='25869',
                           RABBITMQ_NODENAME='continew_team@localhost',
                           RABBITMQ_CTL_ERL_ARGS='+S 2:2 -setcookie ' + keys['broker'])
            subprocess.run([str(ctl), 'shutdown'], env=ctl_env, check=True, timeout=60, creationflags=HIDDEN)
        elif birth(row['pid']) == row['created']:
            subprocess.run(['taskkill.exe', '/PID', str(row['pid']), '/T', '/F'],
                           check=True, stdout=subprocess.DEVNULL, creationflags=HIDDEN)
        wait(name + ' 停止', lambda: name not in live() and not listening(PORTS.get(name, 11434)), 45)
        save(state, live())


def doctor():
    for name in ('mysql', 'redis', 'rabbit', 'erlang', 'neo4j', 'nginx', 'python', 'jdk', 'ollama', 'models'):
        require(name in paths and paths[name].exists(), '检查配置项 ' + name)
    for path in (paths['jdk'] / 'bin/java.exe', paths['neo4j'] / 'bin/neo4j.bat',
                 paths['redis'].with_name('redis-cli.exe'), paths['rabbit'].with_name('rabbitmqctl.bat')):
        require(path.is_file(), '缺少 ' + str(path))
    import importlib.util
    for module in ('cryptography', 'pypdf', 'defusedxml', 'sqlite_vec'):
        require(importlib.util.find_spec(module), '请在配置的 python 环境安装 ' + module)
    if 'face' in paths:
        require((paths['face'] / 'venv/Scripts/python.exe').is_file(), '检查 face 环境或留空禁用人脸')
        for model in ('det_10g.onnx', 'w600k_r50.onnx', '1k3d68.onnx'):
            require((paths['face'] / 'models/buffalo_l' / model).is_file(), '缺少人脸模型 ' + model)
    if not live():
        used = [p for p in [*(PORTS[n] for n in components()), *EXTRA] if listening(p)]
        require(not used, f'端口已被其他程序占用 {used}，不会接管')
    print('本机路径与端口检查通过', home)


def start():
    doctor()
    before = live()
    if not before and (not JAR.is_file() or not (UI / 'dist/index.html').is_file()):
        build()
    try:
        if not before:
            (home / 'logs').mkdir(exist_ok=True)
            (home / 'temp').mkdir(exist_ok=True)
            shutil.copy2(JAR, home / 'team.jar')
            start_data()
            start_broker()
            start_graph()
            start_models()
        else:
            require(all(n in before and ready(n) for n in components() if n not in
                        ('api', 'secondary', 'worker', 'nginx')) and listening(11434),
                    '基础服务不完整，请先执行 stop 再 start')
        for name in ('api', 'worker', 'secondary'):
            if name not in before:
                java_service(name)
            if name == 'api':
                sql('source', "GRANT SELECT ON continew_admin.training_document TO 'reader'@'127.0.0.1'")
        if 'nginx' not in before:
            gateway()
        require(status(), '启动后检查失败')
    except BaseException:
        stop([name for name in live() if name not in before])
        raise


def main():
    action = sys.argv[1] if len(sys.argv) > 1 else 'start'
    require(action in ('start', 'stop', 'restart', 'build', 'status', 'doctor'),
            'Team.cmd [doctor|build|start|status|stop|restart]')
    configure()
    with (home / 'launcher.lock').open('a+b') as lock:
        try:
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError as exc:
            raise RuntimeError('本套服务正在启动或停止，请等待当前命令结束') from exc
        runtime()
        if action in ('stop', 'restart'):
            stop([n for n in ['ollama', *PORTS] if n in live()])
            print('本套服务已停止，数据保留')
        if action in ('start', 'restart'):
            start()
        elif action == 'build':
            build()
        elif action == 'doctor':
            doctor()
        elif action == 'status' and not status():
            return 1
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (RuntimeError, ImportError, KeyError, OSError, ValueError) as error:
        print('启动工具提示', error, '配置', CONFIG)
        sys.exit(1)
    except Exception as error:
        print('操作失败', type(error).__name__, '请检查本机日志和端口')
        sys.exit(1)
