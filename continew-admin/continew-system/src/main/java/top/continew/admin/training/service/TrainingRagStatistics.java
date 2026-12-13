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

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;

/**
 * 内网索引运行统计的 RMI 远程接口。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
public interface TrainingRagStatistics extends Remote {

    String BINDING = "TrainingRagStatistics";

    /**
     * 查询待处理、处理中及失败的任务数量。
     *
     * @return 按查询顺序排列的三个任务数量
     * @throws RemoteException 无法获取远程统计
     */
    long[] counts() throws RemoteException;

    /**
     * 通过远程注册表读取实时任务数量。
     *
     * @param host 索引服务地址
     * @param port RMI 注册表端口
     * @return 按待处理、处理中及失败排列的三个数量
     * @throws Exception 无法连接或查找远程服务
     */
    static long[] fetch(String host, int port) throws Exception {
        var service =
            (TrainingRagStatistics) LocateRegistry.getRegistry(host, port).lookup(BINDING);
        return service.counts();
    }
}
