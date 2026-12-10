export default {
    accountId: "03ff7457e35945338596bd25003143da",
    worker: {
        name: "corto-studio-privacy",
        compatibilityDate: "2026-12-03",
        workersDev: true,
        observability: {
            enabled: true,
            headSamplingRate: 0.1,
            traces: {
                enabled: true,
                headSamplingRate: 0.1,
            },
        },
    },
};
