package app.folderslim;

final class Job {
    enum State { WAITING, ENCODING, SAVING, DONE, SKIPPED, ERROR, CANCELLED }

    final Video video;
    State state = State.WAITING;
    String note = "";
    String output = "";
    long written;
    int progress;

    Job(Video video) { this.video = video; }

    void set(State status, String detail) {
        state = status;
        note = detail;
        if (state == State.WAITING) {
            progress = 0;
            written = 0;
            output = "";
        }
    }

    boolean active() { return state == State.ENCODING || state == State.SAVING; }

    boolean finished() { return !active() && state != State.WAITING; }

    void recover() {
        if (active()) set(State.WAITING, "上次中断，将重新处理本条");
    }

    String label() {
        return switch (state) {
            case WAITING -> "等待";
            case ENCODING -> "转码 " + progress + "%";
            case SAVING -> "写入";
            case DONE -> "已完成";
            case SKIPPED -> "跳过";
            case ERROR -> "失败";
            case CANCELLED -> "取消";
        };
    }
}
