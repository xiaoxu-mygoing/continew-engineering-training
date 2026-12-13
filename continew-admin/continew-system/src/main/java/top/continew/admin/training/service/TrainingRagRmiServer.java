/*
 * Copyright (c) 2022-present Charles7c Authors. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package top.continew.admin.training.service;

import org.springframework.beans.factory.annotation.Value;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.UnicastRemoteObject;

/**
 * 注册只读运行统计，并在索引服务退出时释放监听端口。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
class TrainingRagRmiServer {

    private final TrainingRagJobs jobs;
    @Value("${TRAINING_RAG_RMI_BIND:127.0.0.1}")
    private String address;
    @Value("${TRAINING_RAG_RMI_PORT:18122}")
    private int port;
    private Registry registry;
    private TrainingRagStatistics statistics;

    TrainingRagRmiServer(TrainingRagJobs jobs) {
        this.jobs = jobs;
    }

    @PostConstruct
    void start() throws RemoteException {
        RMIServerSocketFactory sockets = number -> new ServerSocket(number, 20,
            InetAddress.getByName(address));
        registry = LocateRegistry.createRegistry(port, null, sockets);
        statistics = () -> {
            try {
                var counts = jobs.counts();
                return new long[] {counts.pending(), counts.running(), counts.failed()};
            } catch (RuntimeException e) {
                throw new RemoteException("无法读取索引统计");
            }
        };
        try {
            var stub = UnicastRemoteObject.exportObject(statistics, port, null, sockets);
            registry.rebind(TrainingRagStatistics.BINDING, stub);
        } catch (RemoteException e) {
            stop();
            throw e;
        }
    }

    @PreDestroy
    void stop() throws RemoteException {
        if (statistics != null) {
            try {
                UnicastRemoteObject.unexportObject(statistics, true);
            } catch (NoSuchObjectException ignored) {
                // The registry can start before the object is exported.
            }
        }
        if (registry != null) {
            UnicastRemoteObject.unexportObject(registry, true);
        }
    }
}
