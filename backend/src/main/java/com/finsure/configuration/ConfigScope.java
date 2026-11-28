package com.finsure.configuration;

/** Scopes at which a configuration value can be set, from least to most specific. */
public enum ConfigScope {
    PLATFORM, ORGANIZATION, COMPANY, STORE, USER
}
