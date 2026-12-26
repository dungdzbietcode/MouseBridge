package com.dung.mousebridge;

interface IMouseService {
    void destroy() = 16777114;
    String start() = 1;
    void stop() = 2;
    void setSens(int percent) = 3;
    String log() = 4;
}
