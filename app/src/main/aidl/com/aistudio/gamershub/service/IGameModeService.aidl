package com.aistudio.gamershub.service;

interface IGameModeService {
    String setGameMode(String packageName, boolean performance) = 0;
    void destroy() = 16777114;
}
