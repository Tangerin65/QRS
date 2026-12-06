package com.ruoyi.system.service;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.springframework.stereotype.Component;

@Component
public class ArchiveMaintenanceGate {
    private final ReentrantReadWriteLock lock=new ReentrantReadWriteLock(true);
    public boolean enterRequest() { return lock.readLock().tryLock(); }
    public void leaveRequest() { lock.readLock().unlock(); }
    public void beginSnapshot() { lock.writeLock().lock(); }
    public void endSnapshot() { lock.writeLock().unlock(); }
}
