// Notices when the game stands still for more than half a second, as in a GPU hang, and writes
// it down with the time. A thread of its own watches, so a hang that never ends is logged too.
//
// stalls.csv has one line per event: time of day, ns since the phone started, seconds since the
// game started, what, how many ms so far or in all, and what the game was doing.
//   began    the game thread has not finished a frame for 500 ms
//   over     it has, after this long
//   screen   the screen showed no new picture for this long
#pragma once
#include <android/log.h>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <ctime>
#include <mutex>
#include <string>
#include <thread>

class StallLog {
public:
    static constexpr int64_t kLimitNs = 500'000'000;

    ~StallLog() { close(); }
    void open(const std::string& path) {
        path_ = path;
        startNs_ = lastNs_ = nowNs();
        stop_ = false;
        watcher_ = std::thread([this] { watch(); });
    }
    // Before the game stops on purpose.
    void close() {
        stop_ = true;
        if (watcher_.joinable()) watcher_.join();
    }
    // What the game thread does next. The text must be a literal.
    void doing(const char* what) { doing_ = what; }
    // The game thread has finished a frame.
    void frameDone() {
        const int64_t now = nowNs(), gap = now - lastNs_.exchange(now);
        if (gap <= kLimitNs) return;
        count_++;
        longestNs_ = std::max<int64_t>(longestNs_, gap);
        write("over", now, gap, doing_);
    }
    // When a picture got to the screen, from the system.
    void shown(int64_t atNs) {
        if (shownNs_ && atNs - shownNs_ > kLimitNs) write("screen", atNs, atNs - shownNs_, "");
        shownNs_ = std::max(shownNs_, atNs);
    }
    int count() const { return count_; }
    float longestSeconds() const { return float(double(longestNs_) * 1e-9); }

    static int64_t nowNs() {
        timespec t;
        clock_gettime(CLOCK_MONOTONIC, &t);
        return int64_t(t.tv_sec) * 1'000'000'000 + t.tv_nsec;
    }

private:
    void watch() {
        int64_t told = 0;
        while (!stop_) {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
            const int64_t last = lastNs_, now = nowNs();
            if (now - last <= kLimitNs || told == last || stop_) continue;
            told = last;
            write("began", now, now - last, doing_);
        }
    }
    void write(const char* what, int64_t atNs, int64_t lengthNs, const char* doing) {
        std::lock_guard<std::mutex> hold(mutex_);
        char day[32];
        const time_t now = time(nullptr);
        tm local;
        strftime(day, sizeof day, "%Y-%m-%d %H:%M:%S", localtime_r(&now, &local));
        const double second = double(atNs - startNs_) * 1e-9, ms = double(lengthNs) * 1e-6;
        __android_log_print(ANDROID_LOG_WARN, "TestGame", "stall %s at %.1f s: %.0f ms %s", what, second, ms, doing);
        if (FILE* f = fopen(path_.c_str(), "a")) {
            fprintf(f, "%s,%lld,%.3f,%s,%.0f,%s\n", day, static_cast<long long>(atNs), second, what, ms, doing);
            fclose(f);
        }
    }

    std::string path_;
    std::thread watcher_;
    std::mutex mutex_;
    std::atomic<bool> stop_{true};
    std::atomic<int64_t> lastNs_{0}, longestNs_{0};
    std::atomic<const char*> doing_{"starting"};
    std::atomic<int> count_{0};
    int64_t startNs_ = 0, shownNs_ = 0;
};
