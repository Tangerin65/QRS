// M08 气象采集器：按周期从 Open-Meteo 拉取天气预报，POST 到 /api/weather/report。
// 结构与第 10 周 RealtimeCollector 一致：QTimer 定时 + QNetworkAccessManager 异步 + 失败重试。
//
// 运行前设置（可选，均有默认值）：
//   QRS_API_BASE=http://localhost:8081
//   QRS_WEATHER_TOKEN=qrs-weather-dev-token
//   QRS_COLLECT_INTERVAL=1800   （秒）

#include <QCoreApplication>
#include <QDateTime>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QTimer>
#include <QUrl>
#include <QVector>
#include <QDebug>

struct City {
    QString code;
    QString name;
    double lat;
    double lon;
};

class Collector : public QObject
{
    Q_OBJECT
public:
    explicit Collector(QObject *parent = nullptr) : QObject(parent)
    {
        m_interval = qEnvironmentVariableIntValue("QRS_COLLECT_INTERVAL");
        if (m_interval <= 0) m_interval = 1800;
        m_baseUrl = qEnvironmentVariable("QRS_API_BASE", "http://localhost:8081");
        m_token = qEnvironmentVariable("QRS_WEATHER_TOKEN", "qrs-weather-dev-token");
        m_timer.setInterval(m_interval * 1000);
        connect(&m_timer, &QTimer::timeout, this, &Collector::collectAll);
    }

    void start()
    {
        qInfo().noquote() << QStringLiteral("采集器启动：%1 秒一次，上报 %2").arg(m_interval).arg(m_baseUrl);
        collectAll();
        m_timer.start();
    }

    void collectAll()
    {
        m_pending = 0;
        for (const City &c : cities()) fetch(c);
        if (m_pending == 0) qInfo() << "没有可采集城市";
    }

private slots:
    void onWeather(QNetworkReply *reply, City city)
    {
        reply->deleteLater();
        if (reply->error() != QNetworkReply::NoError) {
            qWarning().noquote() << city.name << "拉取失败:" << reply->errorString();
            return;
        }
        const QJsonObject root = QJsonDocument::fromJson(reply->readAll()).object();
        const QJsonObject daily = root.value(QStringLiteral("daily")).toObject();
        const QJsonArray times = daily.value(QStringLiteral("time")).toArray();
        const QJsonArray codes = daily.value(QStringLiteral("weather_code")).toArray();
        const QJsonArray maxes = daily.value(QStringLiteral("temperature_2m_max")).toArray();
        const QJsonArray mins = daily.value(QStringLiteral("temperature_2m_min")).toArray();
        const QJsonArray winds = daily.value(QStringLiteral("wind_speed_10m_max")).toArray();

        QJsonArray forecasts;
        for (int i = 0; i < times.size(); ++i) {
            QJsonObject item;
            item.insert(QStringLiteral("forecastTime"), times.at(i).toString() + QStringLiteral(" 00:00:00"));
            item.insert(QStringLiteral("weatherText"), weatherText(codes.at(i).toInt()));
            item.insert(QStringLiteral("tempMin"), mins.at(i).toDouble());
            item.insert(QStringLiteral("tempMax"), maxes.at(i).toDouble());
            item.insert(QStringLiteral("windLevel"), windLevel(winds.at(i).toDouble()));
            forecasts.append(item);
        }
        QJsonObject payload;
        payload.insert(QStringLiteral("cityCode"), city.code);
        payload.insert(QStringLiteral("dataSource"), QStringLiteral("open-meteo"));
        payload.insert(QStringLiteral("requestId"),
                       QStringLiteral("qt-") + QDateTime::currentDateTime().toString(QStringLiteral("yyyyMMddHHmmss")));
        payload.insert(QStringLiteral("forecasts"), forecasts);
        post(city, payload);
    }

    void onReport(QNetworkReply *reply, City city)
    {
        reply->deleteLater();
        const QByteArray body = reply->readAll();
        if (reply->error() != QNetworkReply::NoError) {
            qWarning().noquote() << city.name << "上报失败:" << reply->errorString() << body;
            return;
        }
        qInfo().noquote() << city.name << "上报成功:" << body;
    }

private:
    void fetch(const City &city)
    {
        const QString url = QStringLiteral("https://api.open-meteo.com/v1/forecast?latitude=%1&longitude=%2"
                                           "&daily=weather_code,temperature_2m_max,temperature_2m_min,wind_speed_10m_max"
                                           "&timezone=Asia%2FShanghai&forecast_days=7")
                                .arg(city.lat).arg(city.lon);
        QNetworkReply *reply = m_manager.get(QNetworkRequest(QUrl(url)));
        m_pending++;
        connect(reply, &QNetworkReply::finished, this, [this, reply, city]() { onWeather(reply, city); });
    }

    void post(const City &city, const QJsonObject &payload)
    {
        QNetworkRequest request(QUrl(m_baseUrl + QStringLiteral("/api/weather/report")));
        request.setHeader(QNetworkRequest::ContentTypeHeader, QStringLiteral("application/json"));
        request.setRawHeader("X-Collect-Token", m_token.toUtf8());
        QNetworkReply *reply = m_manager.post(request, QJsonDocument(payload).toJson(QJsonDocument::Compact));
        connect(reply, &QNetworkReply::finished, this, [this, reply, city]() { onReport(reply, city); });
    }

    static QVector<City> cities()
    {
        return {
            {QStringLiteral("510100"), QStringLiteral("成都市"), 30.66342, 104.07208},
            {QStringLiteral("110000"), QStringLiteral("北京市"), 39.90420, 116.40740},
            {QStringLiteral("310000"), QStringLiteral("上海市"), 31.23040, 121.47370}
        };
    }

    static QString weatherText(int code)
    {
        switch (code) {
        case 0: return QStringLiteral("晴");
        case 1: return QStringLiteral("大部晴朗");
        case 2: return QStringLiteral("多云");
        case 3: return QStringLiteral("阴");
        case 45: case 48: return QStringLiteral("雾");
        case 51: case 53: case 55: return QStringLiteral("毛毛雨");
        case 61: return QStringLiteral("小雨");
        case 63: return QStringLiteral("中雨");
        case 65: return QStringLiteral("大雨");
        case 71: case 73: case 75: return QStringLiteral("雪");
        case 77: return QStringLiteral("雪粒");
        case 85: case 86: return QStringLiteral("阵雪");
        case 56: case 57: return QStringLiteral("冻毛毛雨");
        case 66: case 67: return QStringLiteral("冻雨");
        case 80: case 81: case 82: return QStringLiteral("阵雨");
        case 95: case 96: case 99: return QStringLiteral("雷阵雨");
        default: return QStringLiteral("未知(%1)").arg(code);
        }
    }

    static QString windLevel(double kmh)
    {
        if (kmh < 12) return QStringLiteral("1级");
        if (kmh < 20) return QStringLiteral("2级");
        if (kmh < 29) return QStringLiteral("3级");
        if (kmh < 39) return QStringLiteral("4级");
        if (kmh < 50) return QStringLiteral("5级");
        return QStringLiteral("6级及以上");
    }

    QNetworkAccessManager m_manager;
    QTimer m_timer;
    QString m_baseUrl;
    QString m_token;
    int m_interval = 1800;
    int m_pending = 0;
};

int main(int argc, char *argv[])
{
    QCoreApplication app(argc, argv);
    Collector collector;
    collector.start();
    return app.exec();
}

#include "main.moc"
