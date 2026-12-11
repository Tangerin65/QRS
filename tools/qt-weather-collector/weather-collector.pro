# Qt 气象采集器（M08）：定时拉取 Open-Meteo，经 IF-060 上报到档案管理系统
QT += core network
QT -= gui
CONFIG += console c++11
CONFIG -= app_bundle
TEMPLATE = app
TARGET = weather-collector

SOURCES += main.cpp
