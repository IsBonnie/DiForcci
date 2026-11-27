
const MENSAGEM_SESSAO_EXPIRADA = "Sua sessão expirou. Entre novamente para continuar.";
let redirecionamentoLoginAgendado = false;

function isRedirecionamentoParaLogin(resposta) {
    if (!resposta) return false;
    const urlFinal = String(resposta.url || "").toLowerCase();
    return Boolean(resposta.redirected && (urlFinal.includes("/login.html") || urlFinal.endsWith("/login")));
}

function notificarERedirecionarSessaoExpirada() {
    itensPreviaRemessaAtual = [];
    itemPreviaSelecionado = null;
    itemPreviaResolucaoSelecionado = null;
    previaIdRemessaAtual = null;
    salvamentoRemessaEmAndamento = false;
    resolucaoDivergenciaEmAndamento = false;
    estadoPreviaIncertoPorFalhaRede = false;

    const idsAvisos = [
        "aviso-remessa",
        "aviso-historico-remessas",
        "aviso-resolver-divergencia",
        "aviso-confirmar-salvar",
        "aviso-cadastro-rapido",
        "aviso-detalhes-remessa",
        "aviso-produtos",
        "aviso-estoque"
    ];
    idsAvisos.forEach(id => {
        const el = document.getElementById(id);
        if (el) {
            el.textContent = MENSAGEM_SESSAO_EXPIRADA;
            if (id !== "aviso-produtos" && id !== "aviso-estoque") {
                el.className = "aviso-erro";
            }
        }
    });

    atualizarEstadoBotaoSalvarRemessa();

    if (!redirecionamentoLoginAgendado) {
        redirecionamentoLoginAgendado = true;
        setTimeout(() => {
            window.location.assign("/login.html?expirada=true");
        }, 900);
    }
}

function criarErroSessaoExpirada() {
    notificarERedirecionarSessaoExpirada();
    const erro = new Error(MENSAGEM_SESSAO_EXPIRADA);
    erro.sessaoExpirada = true;
    erro.statusHttp = 401;
    return erro;
}

async function processarRespostaJsonApi(resposta, mensagemPadraoErro = "Não foi possível processar a solicitação no servidor.") {
    if (!resposta) {
        throw new Error(mensagemPadraoErro);
    }

    if (resposta.status === 401 || isRedirecionamentoParaLogin(resposta)) {
        throw criarErroSessaoExpirada();
    }

    if (resposta.status === 204) {
        return null;
    }

    const contentType = String(resposta.headers.get("content-type") || "").toLowerCase();

    if (contentType.includes("text/html")) {
        let textoHtml = "";
        try {
            textoHtml = await resposta.text();
        } catch (_) {}

        const htmlLower = textoHtml.toLowerCase();
        const urlFinal = String(resposta.url || "").toLowerCase();
        const parecePaginaLogin = urlFinal.includes("/login")
            || (htmlLower.includes("acesso administrativo") && htmlLower.includes("action=\"/login\""));

        if (parecePaginaLogin) {
            throw criarErroSessaoExpirada();
        }

        const msgHtmlInesperado = !resposta.ok
            ? `${mensagemPadraoErro} (HTTP ${resposta.status}).`
            : "O servidor retornou uma resposta em formato inesperado (HTML). Verifique a comunicação e tente novamente.";
        const erroHtml = new Error(msgHtmlInesperado);
        erroHtml.statusHttp = resposta.status;
        erroHtml.htmlInesperado = true;
        throw erroHtml;
    }

    if (!resposta.ok) {
        let mensagemServidor = null;
        if (contentType.includes("application/json")) {
            try {
                const erroBody = await resposta.json();
                if (erroBody && typeof (erroBody.erro || erroBody.message) === "string") {
                    mensagemServidor = (erroBody.erro || erroBody.message).trim();
                }
            } catch (_) {}
        } else {
            try {
                const textoBruto = await resposta.text();
                if (textoBruto && textoBruto.trim().startsWith("{")) {
                    const erroBody = JSON.parse(textoBruto);
                    if (erroBody && typeof (erroBody.erro || erroBody.message) === "string") {
                        mensagemServidor = (erroBody.erro || erroBody.message).trim();
                    }
                }
            } catch (_) {}
        }

        const mensagemFinal = mensagemServidor || `${mensagemPadraoErro} (HTTP ${resposta.status}).`;
        const erroHttp = new Error(mensagemFinal);
        erroHttp.statusHttp = resposta.status;
        erroHttp.mensagemServidor = mensagemServidor;
        throw erroHttp;
    }

    try {
        return await resposta.json();
    } catch (_) {
        const erroParse = new Error("O servidor retornou uma resposta em formato inválido. Tente novamente.");
        erroParse.statusHttp = resposta.status;
        throw erroParse;
    }
}

async function obterTokenCsrfSeguro() {
    const respostaCsrf = await fetch("/csrf", {
        credentials: "same-origin",
        headers: { "Accept": "application/json" }
    });
    const csrf = await processarRespostaJsonApi(
        respostaCsrf,
        "Não foi possível obter o token de segurança da sessão"
    );
    if (!csrf || !csrf.token || !csrf.headerName) {
        throw new Error("Não foi possível validar o token de segurança da sessão.");
    }
    return csrf;
}

function isFalhaDeRede(erro) {
    if (!erro) return false;
    if (erro instanceof TypeError && !erro.statusHttp && !erro.htmlInesperado) {
        return true;
    }
    const msg = String(erro.message || "").toLowerCase();
    return msg.includes("failed to fetch") || msg.includes("networkerror") || msg.includes("load failed");
}

document.addEventListener("DOMContentLoaded", () => {
    carregarProdutos();
    configurarTelaProdutos();
    configurarTelaRemessas();

    const links = document.querySelectorAll("[data-modulo]");
    const mensagem = document.getElementById("mensagem-modulo");

    links.forEach(link => {
    link.addEventListener("click", (event) => {
        event.preventDefault();

        const modulo = link.dataset.modulo;

        if (modulo === "Produtos") {
            document.getElementById("secao-estoque").hidden = true;
            document.getElementById("secao-remessas").hidden = true;
            document.querySelector(".indicadores").hidden = true;
            document.querySelector(".painel:not(#secao-produtos):not(#secao-estoque):not(#secao-remessas)").hidden = true;
            document.getElementById("secao-produtos").hidden = false;
            document.querySelector(".topbar h1").textContent = "Produtos";
            document.querySelector(".topbar p").textContent =
                "Cadastro e consulta de produtos";
                document.querySelectorAll(".menu a").forEach(item => {
                item.classList.remove("ativo");
            });

            link.classList.add("ativo");
            listarProdutosNaTabela();

            } else if (modulo === "Estoque") {

    // Esconde a visão geral
    document.querySelector(".indicadores").hidden = true;
    document.querySelector(".painel:not(#secao-produtos):not(#secao-estoque):not(#secao-remessas)").hidden = true;

    // Esconde Produtos e Remessas e mostra Estoque
    document.getElementById("secao-produtos").hidden = true;
    document.getElementById("secao-remessas").hidden = true;
    document.getElementById("secao-estoque").hidden = false;

    // Atualiza o cabeçalho
    document.querySelector(".topbar h1").textContent = "Estoque";
    document.querySelector(".topbar p").textContent =
        "Consulta e gerenciamento de estoque";

    // Atualiza o menu selecionado
    document.querySelectorAll(".menu a").forEach(item => {
        item.classList.remove("ativo");
    });

    link.classList.add("ativo");
    carregarEstoque();
        } else if (modulo === "Remessas") {

    // Esconde visão geral, produtos e estoque
    document.querySelector(".indicadores").hidden = true;
    document.querySelector(".painel:not(#secao-produtos):not(#secao-estoque):not(#secao-remessas)").hidden = true;
    document.getElementById("secao-produtos").hidden = true;
    document.getElementById("secao-estoque").hidden = true;
    document.getElementById("secao-remessas").hidden = false;

    // Atualiza o cabeçalho
    document.querySelector(".topbar h1").textContent = "Remessas";
    document.querySelector(".topbar p").textContent =
        "Prévia e conciliação de notas fiscais";

    // Atualiza o menu selecionado
    document.querySelectorAll(".menu a").forEach(item => {
        item.classList.remove("ativo");
    });

    link.classList.add("ativo");
        } else {
            document.getElementById("secao-produtos").hidden = true;
            document.getElementById("secao-estoque").hidden = true;
            document.getElementById("secao-remessas").hidden = true;
            document.querySelector(".indicadores").hidden = false;
            document.querySelector(".painel:not(#secao-produtos):not(#secao-estoque):not(#secao-remessas)").hidden = false;
            document.querySelector(".topbar h1").textContent = modulo;
            document.querySelector(".topbar p").textContent =
                 "Módulo em desenvolvimento";

            mensagem.textContent =
                `O módulo ${modulo} será implementado nas próximas etapas.`;

            document.querySelectorAll(".menu a").forEach(item => {
                item.classList.remove("ativo");
            });

            link.classList.add("ativo");
        }
        
        });

});

    fetch("/csrf", { credentials: "same-origin" })
    .then(resposta => resposta.json())
    .then(csrf => {
        const formulario = document.querySelector(".logout-form");
        const campo = document.createElement("input");

        campo.type = "hidden";
        campo.name = csrf.parameterName;
        campo.value = csrf.token;

        formulario.appendChild(campo);
    })
    .catch(erro => console.error("Erro ao preparar logout:", erro));
});

async function carregarProdutos() {
    const indicador = document.getElementById("total-produtos");

    try {
        const resposta = await fetch("/produtos", {
            credentials: "same-origin",
            headers: { "Accept": "application/json" }
        });

        const dados = await processarRespostaJsonApi(
            resposta,
            "Não foi possível carregar os produtos"
        );

        if (Array.isArray(dados)) {
            indicador.textContent = dados.length;
        } else if (dados && Array.isArray(dados.content)) {
            indicador.textContent = dados.totalElements ?? dados.content.length;
        } else {
            indicador.textContent = "—";
            console.warn("Formato inesperado em /produtos:", dados);
        }

    } catch (erro) {
        console.error("Erro ao carregar produtos:", erro);
        indicador.textContent = "—";
    }
}

async function listarProdutosNaTabela() {
    const tbody = document.getElementById("lista-produtos");
    const aviso = document.getElementById("aviso-produtos");

    tbody.innerHTML = "";
    aviso.textContent = "Carregando produtos...";

    try {
        const resposta = await fetch("/produtos", {
            credentials: "same-origin",
            headers: { "Accept": "application/json" }
        });

        const produtos = await processarRespostaJsonApi(
            resposta,
            "Não foi possível carregar os produtos"
        );

        if (!Array.isArray(produtos)) {
            throw new Error("A API não retornou uma lista de produtos.");
        }

        produtosCadastrados = produtos;

        aviso.textContent = "";

        if (produtos.length === 0) {
            const linha = tbody.insertRow();
            const celula = linha.insertCell();
            celula.colSpan = 5;
            celula.textContent = "Nenhum produto cadastrado.";
            return;
        }

        renderizarTabelaProdutos(produtos);

    } catch (erro) {
        console.error("Erro ao listar produtos:", erro);
        aviso.textContent = erro && erro.sessaoExpirada
            ? MENSAGEM_SESSAO_EXPIRADA
            : "Não foi possível carregar os produtos.";
    }
}

let produtosCadastrados = [];
let produtoEmEdicao = null;

function configurarTelaProdutos() {
    const btnNovo = document.getElementById("btn-novo-produto");
    const btnCancelar = document.getElementById("btn-cancelar-produto");
    const formulario = document.getElementById("form-produto");
    const pesquisa = document.getElementById("pesquisa-produtos");
    const areaCadastro = document.getElementById("area-cadastro-produto");

    btnNovo.addEventListener("click", () => {
        produtoEmEdicao = null;
        document.querySelector("#area-cadastro-produto h3").textContent =
        "Cadastrar novo produto";
        document.getElementById("btn-salvar-produto").textContent =
        "Salvar produto";
        formulario.reset();
        areaCadastro.hidden = false;
        document.getElementById("produto-nome").focus();
    });

    btnCancelar.addEventListener("click", () => {
        formulario.reset();
        areaCadastro.hidden = true;
        produtoEmEdicao = null;
    });

    pesquisa.addEventListener("input", () => {
        const termo = pesquisa.value.toLowerCase().trim();

        const filtrados = produtosCadastrados.filter(produto =>
            String(produto.nome ?? "").toLowerCase().includes(termo) ||
            String(produto.id ?? "").includes(termo) ||
            String(produto.ncm ?? "").includes(termo)
        );

        renderizarTabelaProdutos(filtrados);
    });

    formulario.addEventListener("submit", salvarNovoProduto);
}

function renderizarTabelaProdutos(produtos) {
    const tbody = document.getElementById("lista-produtos");
    tbody.innerHTML = "";

    if (produtos.length === 0) {
        const linha = tbody.insertRow();
        const celula = linha.insertCell();
        celula.colSpan = 5;
        celula.textContent = "Nenhum produto encontrado.";
        return;
    }

    produtos.forEach(produto => {
        const linha = tbody.insertRow();

        [
            produto.id,
            produto.nome,
            produto.unidade,
            produto.ncm
        ].forEach(valor => {
            const celula = linha.insertCell();
            celula.textContent = valor ?? "—";
        });

            const acoes = linha.insertCell();

            const btnEditar = document.createElement("button");
            btnEditar.type = "button";
            btnEditar.textContent = "Editar";
            btnEditar.className = "btn-editar";
            btnEditar.addEventListener("click", () => editarProduto(produto));

            acoes.appendChild(btnEditar);
            const btnExcluir = document.createElement("button");
            btnExcluir.type = "button";
            btnExcluir.textContent = "Excluir";
            btnExcluir.className = "btn-excluir";

            btnExcluir.addEventListener("click", () => {
             excluirProduto(produto);
            });

acoes.appendChild(btnExcluir);
          });
}

async function enviarRequisicaoProduto(url, metodo, produto) {
    const csrf = await obterTokenCsrfSeguro();

    const resposta = await fetch(url, {
        method: metodo,
        credentials: "same-origin",
        headers: {
            "Accept": "application/json",
            "Content-Type": "application/json",
            [csrf.headerName]: csrf.token
        },
        body: JSON.stringify(produto)
    });

    return await processarRespostaJsonApi(
        resposta,
        "Não foi possível processar o produto no servidor"
    );
}

async function salvarNovoProduto(event) {
    event.preventDefault();

    const aviso = document.getElementById("aviso-produtos");
    const botao = document.getElementById("btn-salvar-produto");
    const inputCodigo = document.getElementById("produto-codigo-fabrica");

    const produto = {
        nome: document.getElementById("produto-nome").value.trim(),
        codigoFabrica: inputCodigo ? inputCodigo.value.trim() : null,
        unidade: document.getElementById("produto-unidade").value,
        ncm: document.getElementById("produto-ncm").value.trim()
    };

    botao.disabled = true;
    aviso.textContent = "Salvando produto...";

    try {
        const editando = produtoEmEdicao !== null;
        const url = editando
            ? `/produtos/${produtoEmEdicao}`
            : "/produtos";

        const produtoSalvo = await enviarRequisicaoProduto(
            url,
            editando ? "PUT" : "POST",
            produto
        );

        document.getElementById("form-produto").reset();
        document.getElementById("area-cadastro-produto").hidden = true;

        produtoEmEdicao = null;

        await listarProdutosNaTabela();
        await carregarProdutos();
        atualizarConciliacaoAposSalvarProduto(produtoSalvo);

        aviso.textContent = editando
            ? "Produto atualizado com sucesso!"
            : "Produto cadastrado com sucesso!";

    } catch (erro) {
        console.error("Erro ao cadastrar produto:", erro);
        aviso.textContent = "Erro ao salvar produto: " + erro.message;
    } finally {
        botao.disabled = false;
    }
}

function editarProduto(produto) {
    produtoEmEdicao = produto.id;

    document.getElementById("produto-nome").value = produto.nome ?? "";
    const inputCodigo = document.getElementById("produto-codigo-fabrica");
    if (inputCodigo) {
        inputCodigo.value = produto.codigoFabrica ?? "";
    }
    document.getElementById("produto-unidade").value =
        produto.unidade ?? "";
    document.getElementById("produto-ncm").value = produto.ncm ?? "";

    document.querySelector("#area-cadastro-produto h3").textContent =
        "Editar produto";

    document.getElementById("btn-salvar-produto").textContent =
        "Salvar alterações";

    document.getElementById("area-cadastro-produto").hidden = false;
    document.getElementById("area-cadastro-produto").scrollIntoView({
        behavior: "smooth",
        block: "start"
    });
}

async function excluirProduto(produto) {
    const confirmar = confirm(
        `Deseja realmente excluir o produto "${produto.nome}"?`
    );

    if (!confirmar) {
        return;
    }

    const aviso = document.getElementById("aviso-produtos");

    aviso.textContent = "Verificando e excluindo produto...";

    try {
        const csrf = await obterTokenCsrfSeguro();

        const resposta = await fetch(`/produtos/${produto.id}`, {
            method: "DELETE",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                [csrf.headerName]: csrf.token
            }
        });

        if (resposta.status === 409) {
            throw new Error(
                "Este produto possui remessa, estoque ou histórico vinculado e não pode ser excluído."
            );
        }

        if (resposta.status === 404) {
            throw new Error("Produto não encontrado.");
        }

        await processarRespostaJsonApi(resposta, "Erro ao excluir produto");

        await listarProdutosNaTabela();
        await carregarProdutos();

        aviso.textContent = "Produto excluído com sucesso!";

    } catch (erro) {
        console.error("Erro ao excluir produto:", erro);
        aviso.textContent = erro && erro.sessaoExpirada
            ? MENSAGEM_SESSAO_EXPIRADA
            : erro.message;
    }
}


let estoqueCadastrado = [];

async function carregarEstoque() {
    const tbody = document.getElementById("lista-estoque");
    const aviso = document.getElementById("aviso-estoque");

    aviso.textContent = "Carregando estoque...";
    tbody.innerHTML = "";

    try {
        const resposta = await fetch("/estoque", {
            credentials: "same-origin",
            headers: { "Accept": "application/json" }
        });

        const dados = await processarRespostaJsonApi(
            resposta,
            "Não foi possível consultar o estoque"
        );

        if (!Array.isArray(dados)) {
            throw new Error("A API não retornou uma lista.");
        }

        estoqueCadastrado = dados;
        renderizarEstoque(dados);
        atualizarIndicadoresEstoque(dados);

        aviso.textContent = "";

    } catch (erro) {
        console.error("Erro ao carregar estoque:", erro);
        aviso.textContent = erro && erro.sessaoExpirada
            ? MENSAGEM_SESSAO_EXPIRADA
            : "Não foi possível consultar o estoque.";
        tbody.innerHTML = "";

        document.getElementById("estoque-total-produtos").textContent = "—";
        document.getElementById("estoque-total-lotes").textContent = "—";
        document.getElementById("estoque-lotes-vencendo").textContent = "—";
    }
}

function renderizarEstoque(itens) {
    const tbody = document.getElementById("lista-estoque");
    tbody.innerHTML = "";

    if (itens.length === 0) {
        const linha = tbody.insertRow();
        const celula = linha.insertCell();
        celula.colSpan = 6;
        celula.textContent = "Nenhum lote registrado no estoque.";
        return;
    }

    itens.forEach(item => {
        const linha = tbody.insertRow();
        const validadeBruta = item.dataValidade ?? item.data_validade;
        const saldoBruto = item.saldoAtual ?? item.saldo_atual;

        const valores = [
            item.produto,
            item.numeroRemessa ?? item.numero_remessa,
            item.numeroLote ?? item.numero_lote,
            validadeBruta ? formatarData(validadeBruta) : "—",
            item.unidade,
            saldoBruto !== null && saldoBruto !== undefined ? formatarQuantidadeRemessa(saldoBruto) : "—"
        ];

        valores.forEach(valor => {
            const celula = linha.insertCell();
            celula.textContent = valor ?? "—";
        });
    });
}

function atualizarIndicadoresEstoque(itens) {
    const disponiveis = itens.filter(
        item => Number(item.saldoAtual ?? item.saldo_atual) > 0
    );

    const produtos = new Set(
        disponiveis.map(item => item.produtoId ?? item.produto_id)
    );

    const hoje = new Date();
    hoje.setHours(0, 0, 0, 0);

    const limite = new Date(hoje);
    limite.setDate(limite.getDate() + 30);

    const vencendo = disponiveis.filter(item => {
        const dataVal = item.dataValidade ?? item.data_validade;
        if (!dataVal) return false;

        const validade = new Date(String(dataVal).split("T")[0] + "T00:00:00");

        return validade >= hoje && validade <= limite;
    });

    document.getElementById("estoque-total-produtos").textContent =
        produtos.size;

    document.getElementById("estoque-total-lotes").textContent =
        itens.length;

    document.getElementById("estoque-lotes-vencendo").textContent =
        vencendo.length;
}

document.getElementById("pesquisa-estoque")
    .addEventListener("input", function () {

        const termo = this.value.toLowerCase().trim();

        const filtrados = estoqueCadastrado.filter(item =>
            String(item.produto ?? "").toLowerCase().includes(termo) ||
            String(item.numeroRemessa ?? item.numero_remessa ?? "").toLowerCase().includes(termo) ||
            String(item.numeroLote ?? item.numero_lote ?? "").toLowerCase().includes(termo)
        );

        renderizarEstoque(filtrados);
    });

// ==================== MÓDULO REMESSAS (PRÉVIA E CONCILIAÇÃO) ====================

let itensPreviaRemessaAtual = [];
let itemPreviaSelecionado = null;
let itemPreviaResolucaoSelecionado = null;
let previaIdRemessaAtual = null;
let salvamentoRemessaEmAndamento = false;
let resolucaoDivergenciaEmAndamento = false;
let estadoPreviaIncertoPorFalhaRede = false;
let sequenciaAnalisePrevia = 0;
let remessaEmConferencia = null;
let conferenciaEntradaEmAndamento = false;

function configurarTelaRemessas() {
    const inputArquivo = document.getElementById("arquivo-remessa-pdf");
    const form = document.getElementById("form-previa-remessa");

    if (inputArquivo) {
        inputArquivo.addEventListener("change", () => {
            limparResultadosRemessa();
            limparAvisoRemessa();
        });
    }

    if (form) {
        form.addEventListener("submit", enviarPdfPrevia);
    }

    // Configuração das abas internas do módulo Remessas
    const botoesAba = document.querySelectorAll("[data-aba-remessa]");
    const painelNovaRemessa = document.getElementById("painel-nova-remessa");
    const painelHistorico = document.getElementById("painel-historico-remessas");

    botoesAba.forEach(botao => {
        botao.addEventListener("click", () => {
            botoesAba.forEach(b => b.classList.remove("ativo"));
            botao.classList.add("ativo");

            const aba = botao.dataset.abaRemessa;
            if (aba === "nova-remessa") {
                if (painelNovaRemessa) painelNovaRemessa.hidden = false;
                if (painelHistorico) painelHistorico.hidden = true;
            } else if (aba === "historico-remessas") {
                if (painelNovaRemessa) painelNovaRemessa.hidden = true;
                if (painelHistorico) painelHistorico.hidden = false;
                carregarHistoricoRemessas();
            }
        });
    });

    // Fechamento do modal de detalhes
    const btnFechar = document.getElementById("btn-fechar-detalhes");
    const btnFecharRodape = document.getElementById("btn-fechar-modal-rodape");
    const modal = document.getElementById("modal-detalhes-remessa");

    if (btnFechar) btnFechar.addEventListener("click", fecharModalDetalhes);
    if (btnFecharRodape) btnFecharRodape.addEventListener("click", fecharModalDetalhes);

    if (modal) {
        modal.addEventListener("click", (event) => {
            if (event.target === modal) {
                fecharModalDetalhes();
            }
        });
    }

    // Configuração do modal de cadastro rápido de produto a partir da prévia
    const modalCadastroRapido = document.getElementById("modal-cadastro-rapido-produto");
    const btnFecharCadastroRapido = document.getElementById("btn-fechar-cadastro-rapido");
    const btnCancelarCadastroRapido = document.getElementById("btn-cancelar-cadastro-rapido");
    const formCadastroRapido = document.getElementById("form-cadastro-rapido-produto");

    if (btnFecharCadastroRapido) {
        btnFecharCadastroRapido.addEventListener("click", fecharModalCadastroRapido);
    }
    if (btnCancelarCadastroRapido) {
        btnCancelarCadastroRapido.addEventListener("click", fecharModalCadastroRapido);
    }
    if (modalCadastroRapido) {
        modalCadastroRapido.addEventListener("click", (event) => {
            if (event.target === modalCadastroRapido) {
                fecharModalCadastroRapido();
            }
        });
    }
    if (formCadastroRapido) {
        formCadastroRapido.addEventListener("submit", salvarCadastroRapidoProduto);
    }

    // Configuração dos controles de salvamento de remessa (Fase 4.4B)
    const btnSalvarRemessa = document.getElementById("btn-salvar-remessa");
    const inputNumeroRemessa = document.getElementById("remessa-numero-nf");
    const inputDataRemessa = document.getElementById("remessa-data-recebimento");
    const modalConfirmar = document.getElementById("modal-confirmar-salvar-remessa");
    const btnFecharConfirmar = document.getElementById("btn-fechar-confirmar-salvar");
    const btnCancelarConfirmar = document.getElementById("btn-cancelar-confirmar-salvar");
    const btnConfirmarDefinitivo = document.getElementById("btn-confirmar-salvar-definitivo");

    // Configuração do modal de resolução de divergência de unidade (Fase 4.9C)
    const modalResolverDivergencia = document.getElementById("modal-resolver-divergencia-unidade");
    const btnFecharResolver = document.getElementById("btn-fechar-resolver-divergencia");
    const btnCancelarResolver = document.getElementById("btn-cancelar-resolver-divergencia");
    const formResolver = document.getElementById("form-resolver-divergencia");
    const textareaJustificativa = document.getElementById("resolver-justificativa");
    const checkboxConfirmacao = document.getElementById("resolver-confirmacao-checkbox");

    if (btnFecharResolver) {
        btnFecharResolver.addEventListener("click", fecharModalResolverDivergencia);
    }
    if (btnCancelarResolver) {
        btnCancelarResolver.addEventListener("click", fecharModalResolverDivergencia);
    }
    if (modalResolverDivergencia) {
        modalResolverDivergencia.addEventListener("click", (event) => {
            if (event.target === modalResolverDivergencia && !resolucaoDivergenciaEmAndamento) {
                fecharModalResolverDivergencia();
            }
        });
    }
    if (textareaJustificativa) {
        textareaJustificativa.addEventListener("input", validarFormularioResolucaoDivergencia);
    }
    if (checkboxConfirmacao) {
        checkboxConfirmacao.addEventListener("change", validarFormularioResolucaoDivergencia);
    }
    if (formResolver) {
        formResolver.addEventListener("submit", submeterResolucaoDivergencia);
    }

    if (btnSalvarRemessa) {
        btnSalvarRemessa.addEventListener("click", abrirModalConfirmarSalvarRemessa);
    }
    if (inputNumeroRemessa) {
        inputNumeroRemessa.addEventListener("input", atualizarEstadoBotaoSalvarRemessa);
    }
    if (inputDataRemessa) {
        inputDataRemessa.addEventListener("input", atualizarEstadoBotaoSalvarRemessa);
    }
    if (btnFecharConfirmar) {
        btnFecharConfirmar.addEventListener("click", fecharModalConfirmarSalvarRemessa);
    }
    if (btnCancelarConfirmar) {
        btnCancelarConfirmar.addEventListener("click", fecharModalConfirmarSalvarRemessa);
    }
    if (btnConfirmarDefinitivo) {
        btnConfirmarDefinitivo.addEventListener("click", executarSalvarRemessa);
    }
    if (modalConfirmar) {
        modalConfirmar.addEventListener("click", (event) => {
            if (event.target === modalConfirmar && !salvamentoRemessaEmAndamento) {
                fecharModalConfirmarSalvarRemessa();
            }
        });
    }

    // Configuração do modal de conferência física e entrada no estoque (Fase 5)
    const modalConferirEntrada = document.getElementById("modal-conferir-entrada-remessa");
    const btnFecharConferirEntrada = document.getElementById("btn-fechar-conferir-entrada");
    const btnCancelarConferirEntrada = document.getElementById("btn-cancelar-conferir-entrada");
    const formConferirEntrada = document.getElementById("form-conferir-entrada-remessa");

    if (btnFecharConferirEntrada) {
        btnFecharConferirEntrada.addEventListener("click", fecharModalConferirEntrada);
    }
    if (btnCancelarConferirEntrada) {
        btnCancelarConferirEntrada.addEventListener("click", fecharModalConferirEntrada);
    }
    if (modalConferirEntrada) {
        modalConferirEntrada.addEventListener("click", (event) => {
            if (event.target === modalConferirEntrada && !conferenciaEntradaEmAndamento) {
                fecharModalConferirEntrada();
            }
        });
    }
    if (formConferirEntrada) {
        formConferirEntrada.addEventListener("submit", submeterConferenciaEntrada);
    }

    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape") {
            if (modal && !modal.hidden) {
                fecharModalDetalhes();
            }
            if (modalCadastroRapido && !modalCadastroRapido.hidden) {
                fecharModalCadastroRapido();
            }
            if (modalResolverDivergencia && !modalResolverDivergencia.hidden && !resolucaoDivergenciaEmAndamento) {
                fecharModalResolverDivergencia();
            }
            if (modalConfirmar && !modalConfirmar.hidden && !salvamentoRemessaEmAndamento) {
                fecharModalConfirmarSalvarRemessa();
            }
            if (modalConferirEntrada && !modalConferirEntrada.hidden && !conferenciaEntradaEmAndamento) {
                fecharModalConferirEntrada();
            }
        }
    });
}

function exibirAvisoRemessa(mensagem, tipo = "info") {
    const aviso = document.getElementById("aviso-remessa");
    if (!aviso) return;
    aviso.textContent = mensagem;
    aviso.className = `aviso-${tipo}`;
}

function limparAvisoRemessa() {
    const aviso = document.getElementById("aviso-remessa");
    if (!aviso) return;
    aviso.textContent = "";
    aviso.className = "";
}

function limparResultadosRemessa() {
    sequenciaAnalisePrevia++;
    itensPreviaRemessaAtual = [];
    itemPreviaSelecionado = null;
    itemPreviaResolucaoSelecionado = null;
    previaIdRemessaAtual = null;
    salvamentoRemessaEmAndamento = false;
    resolucaoDivergenciaEmAndamento = false;
    estadoPreviaIncertoPorFalhaRede = false;

    const inputNumero = document.getElementById("remessa-numero-nf");
    const inputData = document.getElementById("remessa-data-recebimento");
    const inputOrigem = document.getElementById("remessa-origem");
    const inputObservacoes = document.getElementById("remessa-observacoes");

    if (inputNumero) inputNumero.value = "";
    if (inputData) inputData.value = "";
    if (inputOrigem) inputOrigem.value = "";
    if (inputObservacoes) inputObservacoes.value = "";

    const container = document.getElementById("resultado-remessa-container");
    if (container) {
        container.hidden = true;
    }

    const tbody = document.getElementById("lista-previa-remessa");
    if (tbody) {
        tbody.replaceChildren();
    }

    const elTotal = document.getElementById("remessa-total-itens");
    const elCorrespondente = document.getElementById("remessa-total-correspondentes");
    const elDivergencia = document.getElementById("remessa-total-divergencias");
    const elResolvida = document.getElementById("remessa-total-resolvidas");
    const elNaoCadastrado = document.getElementById("remessa-total-nao-cadastrados");

    if (elTotal) elTotal.textContent = "0";
    if (elCorrespondente) elCorrespondente.textContent = "0";
    if (elDivergencia) elDivergencia.textContent = "0";
    if (elResolvida) elResolvida.textContent = "0";
    if (elNaoCadastrado) elNaoCadastrado.textContent = "0";

    atualizarEstadoBotaoSalvarRemessa();
}

async function enviarPdfPrevia(event) {
    event.preventDefault();

    const inputArquivo = document.getElementById("arquivo-remessa-pdf");
    const botao = document.getElementById("btn-analisar-remessa");

    if (!inputArquivo || !inputArquivo.files || inputArquivo.files.length === 0) {
        limparResultadosRemessa();
        exibirAvisoRemessa("Selecione um arquivo PDF antes de prosseguir.", "alerta");
        return;
    }

    const arquivo = inputArquivo.files[0];

    if (!arquivo.name.toLowerCase().endsWith(".pdf") && arquivo.type !== "application/pdf") {
        limparResultadosRemessa();
        exibirAvisoRemessa("O arquivo selecionado não é um documento PDF válido.", "erro");
        return;
    }

    const tamanhoMaximoBytes = 10 * 1024 * 1024; // 10 MB
    if (arquivo.size > tamanhoMaximoBytes) {
        limparResultadosRemessa();
        exibirAvisoRemessa("O arquivo PDF ultrapassa o limite permitido de 10 MB.", "erro");
        return;
    }

    limparResultadosRemessa();
    limparAvisoRemessa();
    const seqAtual = ++sequenciaAnalisePrevia;

    botao.disabled = true;
    const textoOriginal = botao.textContent;
    botao.textContent = "Analisando nota fiscal...";
    exibirAvisoRemessa("Processando arquivo PDF e conciliando produtos com o catálogo...", "info");

    try {
        const csrf = await obterTokenCsrfSeguro();

        const formData = new FormData();
        formData.append("arquivo", arquivo);

        const resposta = await fetch("/remessas/pdf/previa", {
            method: "POST",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                [csrf.headerName]: csrf.token
            },
            body: formData
        });

        const itensConciliados = await processarRespostaJsonApi(
            resposta,
            "Erro ao processar remessa"
        );

        // Descarta resposta atrasada caso outra análise tenha sido iniciada
        if (seqAtual !== sequenciaAnalisePrevia) {
            return;
        }

        if (!Array.isArray(itensConciliados)) {
            throw new Error("O servidor retornou um formato de dados inválido.");
        }

        if (itensConciliados.length === 0) {
            limparResultadosRemessa();
            exibirAvisoRemessa("Nenhum produto foi identificado no PDF. Verifique se o arquivo contém a seção 'DADOS DO PRODUTO, SERVIÇOS'.", "alerta");
            return;
        }

        itensPreviaRemessaAtual = itensConciliados;
        previaIdRemessaAtual = (Array.isArray(itensConciliados) && itensConciliados[0]?.previaId)
            || resposta.headers.get("X-Previa-Id")
            || null;
        estadoPreviaIncertoPorFalhaRede = false;

        renderizarTabelaPreviaRemessa(itensPreviaRemessaAtual);
        atualizarIndicadoresPreviaRemessa(itensPreviaRemessaAtual);
        sugerirDataRecebimentoAtual();
        atualizarEstadoBotaoSalvarRemessa();

        const container = document.getElementById("resultado-remessa-container");
        if (container) {
            container.hidden = false;
        }

        exibirAvisoRemessa(`Nota fiscal analisada com sucesso: ${itensPreviaRemessaAtual.length} item(ns) encontrado(s).`, "sucesso");

    } catch (erro) {
        if (seqAtual !== sequenciaAnalisePrevia) {
            return;
        }
        console.error("Erro na prévia de remessa:", erro);
        limparResultadosRemessa();
        const msg = isFalhaDeRede(erro)
            ? "Falha de conexão com o servidor ao analisar o PDF. Verifique a comunicação e tente novamente."
            : (erro.message || "Ocorreu um erro ao processar a nota fiscal.");
        exibirAvisoRemessa(msg, "erro");

    } finally {
        if (seqAtual === sequenciaAnalisePrevia) {
            botao.disabled = false;
            botao.textContent = textoOriginal;
        }
    }
}

function renderizarTabelaPreviaRemessa(itens) {
    const tbody = document.getElementById("lista-previa-remessa");
    if (!tbody) return;

    tbody.replaceChildren();

    itens.forEach((item, index) => {
        // Assegura ordem 1..N caso o backend não tenha fornecido explicitamente
        if (!item.ordem) {
            item.ordem = index + 1;
        }

        const linha = document.createElement("tr");

        // Cód. Fábrica
        const celulaCodigo = document.createElement("td");
        celulaCodigo.textContent = item.codigo ?? "—";

        // Produto
        const celulaProduto = document.createElement("td");
        if (item.nomeProduto) {
            const nomeOficial = document.createElement("strong");
            nomeOficial.textContent = item.nomeProduto;
            celulaProduto.append(nomeOficial);

            if (item.descricaoPdf) {
                const subPdf = document.createElement("small");
                subPdf.textContent = `NF: ${item.descricaoPdf}`;
                subPdf.style.display = "block";
                subPdf.style.color = "#75879c";
                subPdf.style.marginTop = "3px";
                subPdf.style.fontSize = "12px";
                celulaProduto.append(subPdf);
            }
        } else if (item.descricaoPdf) {
            const descNota = document.createElement("span");
            descNota.textContent = item.descricaoPdf;
            celulaProduto.append(descNota);

            const avisoNaoCad = document.createElement("small");
            avisoNaoCad.textContent = item.descricaoRequerConferencia
                ? "(Produto não cadastrado — descrição em fallback, requer conferência)"
                : "(Produto não cadastrado — descrição da NF)";
            avisoNaoCad.style.display = "block";
            avisoNaoCad.style.color = "#b91c1c";
            avisoNaoCad.style.marginTop = "3px";
            avisoNaoCad.style.fontSize = "12px";
            avisoNaoCad.style.fontStyle = "italic";
            celulaProduto.append(avisoNaoCad);
        } else {
            const em = document.createElement("em");
            em.textContent = "(Produto não cadastrado — descrição não identificada na NF)";
            em.style.color = "#8b98a5";
            celulaProduto.append(em);
        }

        // Quantidade (invariável)
        const celulaQtd = document.createElement("td");
        celulaQtd.textContent = formatarQuantidadeRemessa(item.quantidade);

        // Unidade NF (fiscal original)
        const celulaUnidadePdf = document.createElement("td");
        celulaUnidadePdf.textContent = item.unidadePdf ?? "—";

        // Unidade Catálogo / Adotada
        const celulaUnidadeCad = document.createElement("td");
        if (item.status === "DIVERGENCIA_RESOLVIDA") {
            const unAdotada = item.unidadeInternaAdotada || item.unidadeCadastrada || "—";
            const containerUn = document.createElement("div");
            containerUn.className = "item-unidade-resolvida-container";
            const strongUn = document.createElement("strong");
            strongUn.textContent = unAdotada;
            const subTexto = document.createElement("span");
            subTexto.className = "item-unidade-original-sub";
            subTexto.textContent = "(adotada no catálogo)";
            containerUn.append(strongUn, subTexto);
            celulaUnidadeCad.append(containerUn);
        } else {
            celulaUnidadeCad.textContent = item.unidadeCadastrada ?? "—";
        }

        // Situação
        const celulaStatus = document.createElement("td");
        const badge = document.createElement("span");
        badge.className = "badge-status";

        if (item.status === "CORRESPONDENTE") {
            badge.classList.add("badge-status-correspondente");
            badge.textContent = "Correspondente";
        } else if (item.status === "DIVERGENCIA_RESOLVIDA") {
            badge.classList.add("badge-status-resolvida");
            badge.textContent = "Divergência resolvida";
        } else if (item.status === "DIVERGENCIA_UNIDADE") {
            badge.classList.add("badge-status-divergencia");
            badge.textContent = "Unidade divergente";
        } else if (item.status === "NAO_CADASTRADO") {
            badge.classList.add("badge-status-nao-cadastrado");
            badge.textContent = "Não cadastrado";
        } else {
            badge.textContent = item.status ?? "—";
        }

        celulaStatus.append(badge);

        // Ações
        const celulaAcoes = document.createElement("td");
        if (item.status === "NAO_CADASTRADO") {
            const btnCadastrar = document.createElement("button");
            btnCadastrar.type = "button";
            btnCadastrar.className = "btn-cadastrar-rapido";
            btnCadastrar.textContent = "+ Cadastrar";
            btnCadastrar.addEventListener("click", () => abrirModalCadastroRapido(item));
            celulaAcoes.append(btnCadastrar);
        } else if (item.status === "DIVERGENCIA_UNIDADE") {
            const btnResolver = document.createElement("button");
            btnResolver.type = "button";
            btnResolver.className = "btn-resolver-divergencia";
            btnResolver.textContent = "Resolver divergência";
            btnResolver.addEventListener("click", () => abrirModalResolverDivergencia(item));
            celulaAcoes.append(btnResolver);
        } else if (item.status === "DIVERGENCIA_RESOLVIDA") {
            const btnDesfazer = document.createElement("button");
            btnDesfazer.type = "button";
            btnDesfazer.className = "btn-desfazer-resolucao";
            btnDesfazer.textContent = "Desfazer resolução";
            btnDesfazer.addEventListener("click", () => desfazerResolucaoDivergencia(item));
            celulaAcoes.append(btnDesfazer);
        } else {
            celulaAcoes.textContent = "—";
        }

        linha.append(
            celulaCodigo,
            celulaProduto,
            celulaQtd,
            celulaUnidadePdf,
            celulaUnidadeCad,
            celulaStatus,
            celulaAcoes
        );

        tbody.append(linha);
    });
}

function abrirModalCadastroRapido(item) {
    const modal = document.getElementById("modal-cadastro-rapido-produto");
    const form = document.getElementById("form-cadastro-rapido-produto");
    if (!modal || !form) return;

    itemPreviaSelecionado = item;
    form.reset();
    limparAvisoCadastroRapido();

    const refCodigo = document.getElementById("rapido-ref-codigo");
    const refUnidade = document.getElementById("rapido-ref-unidade");
    const refDescricao = document.getElementById("rapido-ref-descricao");

    if (refCodigo) refCodigo.textContent = item.codigo ?? "—";
    if (refUnidade) refUnidade.textContent = item.unidadePdf ?? "—";
    if (refDescricao) {
        if (item.descricaoPdf) {
            refDescricao.textContent = item.descricaoRequerConferencia
                ? `${item.descricaoPdf} (requer conferência manual)`
                : item.descricaoPdf;
        } else {
            refDescricao.textContent = "(Descrição não identificada no PDF)";
        }
    }

    const inputCodigo = document.getElementById("rapido-produto-codigo");
    const inputNome = document.getElementById("rapido-produto-nome");
    const selectUnidade = document.getElementById("rapido-produto-unidade");
    const inputNcm = document.getElementById("rapido-produto-ncm");
    const checkRevisao = document.getElementById("rapido-confirmar-revisao");

    if (inputCodigo) {
        inputCodigo.value = String(item.codigo ?? "").trim().slice(0, 30);
    }
    if (inputNome) {
        inputNome.value = String(item.descricaoPdf ?? "").trim().slice(0, 150);
    }
    if (selectUnidade) {
        const unPdf = String(item.unidadePdf ?? "").trim().toUpperCase();
        selectUnidade.value = ["KG", "UN", "CX"].includes(unPdf) ? unPdf : "";
    }
    if (inputNcm) {
        inputNcm.value = "";
    }
    if (checkRevisao) {
        checkRevisao.checked = false;
    }

    modal.hidden = false;

    if (inputNome) {
        inputNome.focus();
        inputNome.select();
    }
}

function fecharModalCadastroRapido() {
    const modal = document.getElementById("modal-cadastro-rapido-produto");
    const form = document.getElementById("form-cadastro-rapido-produto");
    if (form) form.reset();
    limparAvisoCadastroRapido();
    itemPreviaSelecionado = null;
    if (modal) modal.hidden = true;
}

function exibirAvisoCadastroRapido(mensagem, tipo = "erro") {
    const aviso = document.getElementById("aviso-cadastro-rapido");
    if (!aviso) return;
    aviso.textContent = mensagem;
    aviso.className = `aviso-${tipo}`;
}

function limparAvisoCadastroRapido() {
    const aviso = document.getElementById("aviso-cadastro-rapido");
    if (!aviso) return;
    aviso.textContent = "";
    aviso.className = "";
}

// ==================== RESOLUÇÃO DE DIVERGÊNCIA DE UNIDADE (FASE 4.9C) ====================

function abrirModalResolverDivergencia(item) {
    const modal = document.getElementById("modal-resolver-divergencia-unidade");
    const form = document.getElementById("form-resolver-divergencia");
    if (!modal || !form) return;

    itemPreviaResolucaoSelecionado = item;
    form.reset();
    limparAvisoResolverDivergencia();

    const refCodigo = document.getElementById("resolver-ref-codigo");
    const refNome = document.getElementById("resolver-ref-nome");
    const refQtdNf = document.getElementById("resolver-ref-quantidade-nf");
    const refUnNf = document.getElementById("resolver-ref-unidade-nf");
    const refUnCat = document.getElementById("resolver-ref-unidade-catalogo");
    const refResultado = document.getElementById("resolver-ref-resultado-interno");
    const contador = document.getElementById("contador-caracteres-justificativa");
    const btnConfirmar = document.getElementById("btn-confirmar-resolucao");

    const codigo = item.codigo ?? item.codigoFabrica ?? "—";
    const nome = item.nomeProduto ?? item.descricaoPdf ?? "—";
    const qtdFormatada = formatarQuantidadeRemessa(item.quantidade);
    const unNf = item.unidadePdf ?? "—";
    const unCat = item.unidadeCadastrada ?? "—";

    if (refCodigo) refCodigo.textContent = codigo;
    if (refNome) refNome.textContent = nome;
    if (refQtdNf) refQtdNf.textContent = qtdFormatada;
    if (refUnNf) refUnNf.textContent = unNf;
    if (refUnCat) refUnCat.textContent = unCat;
    if (refResultado) refResultado.textContent = `${qtdFormatada} ${unCat}`;

    if (contador) {
        contador.textContent = "0 / 500";
        contador.classList.remove("limite-atingido");
    }

    if (btnConfirmar) {
        btnConfirmar.disabled = true;
        btnConfirmar.textContent = "Confirmar resolução";
    }

    modal.hidden = false;
    document.body.style.overflow = "hidden";

    const textarea = document.getElementById("resolver-justificativa");
    if (textarea) {
        textarea.focus();
    }
}

function fecharModalResolverDivergencia() {
    const modal = document.getElementById("modal-resolver-divergencia-unidade");
    const form = document.getElementById("form-resolver-divergencia");
    if (form) form.reset();
    limparAvisoResolverDivergencia();
    itemPreviaResolucaoSelecionado = null;
    if (modal) modal.hidden = true;
    document.body.style.overflow = "";
}

function exibirAvisoResolverDivergencia(mensagem, tipo = "erro") {
    const aviso = document.getElementById("aviso-resolver-divergencia");
    if (!aviso) return;
    aviso.textContent = mensagem;
    aviso.className = `aviso-${tipo}`;
}

function limparAvisoResolverDivergencia() {
    const aviso = document.getElementById("aviso-resolver-divergencia");
    if (!aviso) return;
    aviso.textContent = "";
    aviso.className = "";
}

function validarFormularioResolucaoDivergencia() {
    const textarea = document.getElementById("resolver-justificativa");
    const checkbox = document.getElementById("resolver-confirmacao-checkbox");
    const btnConfirmar = document.getElementById("btn-confirmar-resolucao");
    const contador = document.getElementById("contador-caracteres-justificativa");

    const texto = textarea ? textarea.value.trim() : "";
    const len = texto.length;

    if (contador) {
        contador.textContent = `${len} / 500`;
        if (len >= 500) {
            contador.classList.add("limite-atingido");
        } else {
            contador.classList.remove("limite-atingido");
        }
    }

    const justificativaValida = len >= 10 && len <= 500;
    const confirmacaoMarcada = checkbox ? checkbox.checked : false;

    if (btnConfirmar) {
        btnConfirmar.disabled = !(justificativaValida && confirmacaoMarcada && !resolucaoDivergenciaEmAndamento);
    }
}

async function submeterResolucaoDivergencia(event) {
    event.preventDefault();

    if (resolucaoDivergenciaEmAndamento) return;

    if (!itemPreviaResolucaoSelecionado || !previaIdRemessaAtual) {
        exibirAvisoResolverDivergencia("Item ou prévia não identificados para resolução.", "erro");
        return;
    }

    const textarea = document.getElementById("resolver-justificativa");
    const checkbox = document.getElementById("resolver-confirmacao-checkbox");
    const btnConfirmar = document.getElementById("btn-confirmar-resolucao");

    const justificativa = textarea ? textarea.value.trim() : "";
    const confirmado = checkbox ? checkbox.checked : false;

    if (justificativa.length < 10 || justificativa.length > 500) {
        exibirAvisoResolverDivergencia("A justificativa deve conter entre 10 e 500 caracteres úteis.", "alerta");
        return;
    }

    if (!confirmado) {
        exibirAvisoResolverDivergencia("Você deve confirmar a declaração antes de prosseguir.", "alerta");
        return;
    }

    const ordem = itemPreviaResolucaoSelecionado.ordem;
    if (!ordem || ordem < 1) {
        exibirAvisoResolverDivergencia("Ordem da ocorrência do item inválida.", "erro");
        return;
    }

    const previaIdAlvo = previaIdRemessaAtual;
    const seqAlvo = sequenciaAnalisePrevia;

    resolucaoDivergenciaEmAndamento = true;
    validarFormularioResolucaoDivergencia();
    atualizarEstadoBotaoSalvarRemessa();

    if (btnConfirmar) {
        btnConfirmar.disabled = true;
        btnConfirmar.textContent = "Gravando resolução...";
    }
    exibirAvisoResolverDivergencia("Enviando resolução ao servidor...", "info");

    try {
        const csrf = await obterTokenCsrfSeguro();

        const payload = {
            produtoId: itemPreviaResolucaoSelecionado.produtoId,
            codigoFabrica: String(itemPreviaResolucaoSelecionado.codigo ?? itemPreviaResolucaoSelecionado.codigoFabrica ?? "").trim(),
            justificativa: justificativa,
            confirmado: true
        };

        const resposta = await fetch(`/remessas/previa/${encodeURIComponent(previaIdAlvo)}/itens/${ordem}/resolucao-unidade`, {
            method: "POST",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                "Content-Type": "application/json",
                [csrf.headerName]: csrf.token
            },
            body: JSON.stringify(payload)
        });

        const itemServidor = await processarRespostaJsonApi(
            resposta,
            "Erro ao resolver divergência"
        );

        // Proteção contra resposta atrasada após troca de prévia
        if (previaIdRemessaAtual !== previaIdAlvo || sequenciaAnalisePrevia !== seqAlvo) {
            return;
        }

        const itemLocal = itensPreviaRemessaAtual.find(i => i.ordem === ordem);
        if (itemLocal) {
            itemLocal.status = itemServidor.status || "DIVERGENCIA_RESOLVIDA";
            itemLocal.divergenciaResolvida = true;
            itemLocal.unidadeInternaAdotada = itemServidor.unidadeInternaAdotada || itemServidor.unidadeCadastrada;
            itemLocal.unidadeCadastrada = itemServidor.unidadeCadastrada || itemLocal.unidadeCadastrada;
            itemLocal.justificativaDivergencia = itemServidor.justificativaDivergencia;
            itemLocal.divergenciaResolvidaPor = itemServidor.divergenciaResolvidaPor;
            itemLocal.dataResolucaoDivergencia = itemServidor.dataResolucaoDivergencia;
        }

        fecharModalResolverDivergencia();
        renderizarTabelaPreviaRemessa(itensPreviaRemessaAtual);
        atualizarIndicadoresPreviaRemessa(itensPreviaRemessaAtual);
        atualizarEstadoBotaoSalvarRemessa();

        const codItem = itemServidor.codigo || (itemLocal ? itemLocal.codigo : "");
        const unAdotada = itemServidor.unidadeInternaAdotada || (itemLocal ? itemLocal.unidadeCadastrada : "");
        exibirAvisoRemessa(
            `Divergência de unidade do item ${codItem} (ocorrência #${ordem}) resolvida com sucesso! Unidade interna adotada: ${unAdotada}.`,
            "sucesso"
        );

    } catch (erro) {
        if (previaIdRemessaAtual !== previaIdAlvo || sequenciaAnalisePrevia !== seqAlvo) {
            return;
        }
        console.error("Erro na resolução de divergência de unidade:", erro);
        if (erro && erro.sessaoExpirada) {
            exibirAvisoResolverDivergencia(MENSAGEM_SESSAO_EXPIRADA, "erro");
            return;
        }
        if (isFalhaDeRede(erro)) {
            estadoPreviaIncertoPorFalhaRede = true;
            atualizarEstadoBotaoSalvarRemessa();
            const msgRede = "Falha de conexão com o servidor. A resolução não pôde ser confirmada e o salvamento foi bloqueado por segurança. Reenvie o PDF em 'Analisar Nota Fiscal' para recuperar o estado atualizado.";
            exibirAvisoResolverDivergencia(msgRede, "erro");
            exibirAvisoRemessa(msgRede, "alerta");
            return;
        }

        let mensagemErro = erro.message || "Erro ao resolver divergência.";
        if (erro.statusHttp === 409 && !mensagemErro.startsWith("Conflito")) {
            mensagemErro = `Conflito (HTTP 409): ${mensagemErro}`;
        } else if (erro.statusHttp === 403 && !mensagemErro.startsWith("Permissão")) {
            mensagemErro = `Permissão negada (HTTP 403): ${mensagemErro}`;
        } else if (erro.statusHttp === 400 && !mensagemErro.startsWith("Dados")) {
            mensagemErro = `Dados inválidos (HTTP 400): ${mensagemErro}`;
        }
        exibirAvisoResolverDivergencia(mensagemErro, "erro");
    } finally {
        resolucaoDivergenciaEmAndamento = false;
        if (btnConfirmar) {
            btnConfirmar.textContent = "Confirmar resolução";
        }
        validarFormularioResolucaoDivergencia();
        atualizarEstadoBotaoSalvarRemessa();
    }
}

async function desfazerResolucaoDivergencia(item) {
    if (resolucaoDivergenciaEmAndamento) return;

    if (!item || !previaIdRemessaAtual) {
        exibirAvisoRemessa("Item ou prévia inválidos para desfazer resolução.", "erro");
        return;
    }

    const ordem = item.ordem;
    if (!ordem || ordem < 1) {
        exibirAvisoRemessa("Ordem da ocorrência do item inválida.", "erro");
        return;
    }

    const codItem = item.codigo ?? item.codigoFabrica ?? "";
    const confirmado = confirm(`Deseja desfazer a resolução de divergência do item ${codItem} (ocorrência #${ordem})? O item retornará para o status 'Unidade divergente'.`);
    if (!confirmado) return;

    const previaIdAlvo = previaIdRemessaAtual;
    const seqAlvo = sequenciaAnalisePrevia;

    resolucaoDivergenciaEmAndamento = true;
    atualizarEstadoBotaoSalvarRemessa();
    exibirAvisoRemessa(`Cancelando resolução de divergência do item ${codItem}...`, "info");

    try {
        const csrf = await obterTokenCsrfSeguro();

        const resposta = await fetch(`/remessas/previa/${encodeURIComponent(previaIdAlvo)}/itens/${ordem}/resolucao-unidade`, {
            method: "DELETE",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                [csrf.headerName]: csrf.token
            }
        });

        const itemServidor = await processarRespostaJsonApi(
            resposta,
            "Erro ao cancelar resolução"
        );

        if (previaIdRemessaAtual !== previaIdAlvo || sequenciaAnalisePrevia !== seqAlvo) {
            return;
        }

        const itemLocal = itensPreviaRemessaAtual.find(i => i.ordem === ordem);
        if (itemLocal) {
            itemLocal.status = itemServidor.status || "DIVERGENCIA_UNIDADE";
            itemLocal.divergenciaResolvida = false;
            delete itemLocal.unidadeInternaAdotada;
            delete itemLocal.justificativaDivergencia;
            delete itemLocal.divergenciaResolvidaPor;
            delete itemLocal.dataResolucaoDivergencia;
        }

        renderizarTabelaPreviaRemessa(itensPreviaRemessaAtual);
        atualizarIndicadoresPreviaRemessa(itensPreviaRemessaAtual);
        atualizarEstadoBotaoSalvarRemessa();

        exibirAvisoRemessa(
            `Resolução de divergência desfeita para o item ${codItem} (ocorrência #${ordem}). O salvamento da remessa está bloqueado até que todos os itens estejam conciliados ou resolvidos.`,
            "alerta"
        );

    } catch (erro) {
        if (previaIdRemessaAtual !== previaIdAlvo || sequenciaAnalisePrevia !== seqAlvo) {
            return;
        }
        console.error("Erro ao cancelar resolução de divergência:", erro);
        if (erro && erro.sessaoExpirada) {
            exibirAvisoRemessa(MENSAGEM_SESSAO_EXPIRADA, "erro");
            return;
        }
        if (isFalhaDeRede(erro)) {
            estadoPreviaIncertoPorFalhaRede = true;
            atualizarEstadoBotaoSalvarRemessa();
            exibirAvisoRemessa(
                "Falha de conexão com o servidor ao cancelar a resolução. O salvamento foi bloqueado por segurança. Reenvie o PDF em 'Analisar Nota Fiscal' para recuperar o estado atualizado.",
                "alerta"
            );
            return;
        }
        exibirAvisoRemessa(erro.message || "Erro ao cancelar resolução.", "erro");
    } finally {
        resolucaoDivergenciaEmAndamento = false;
        atualizarEstadoBotaoSalvarRemessa();
    }
}

async function salvarCadastroRapidoProduto(event) {
    event.preventDefault();

    const inputCodigo = document.getElementById("rapido-produto-codigo");
    const inputNome = document.getElementById("rapido-produto-nome");
    const selectUnidade = document.getElementById("rapido-produto-unidade");
    const inputNcm = document.getElementById("rapido-produto-ncm");
    const checkRevisao = document.getElementById("rapido-confirmar-revisao");
    const btnSalvar = document.getElementById("btn-salvar-cadastro-rapido");

    const codigoFabrica = inputCodigo ? inputCodigo.value.trim() : "";
    const nome = inputNome ? inputNome.value.trim() : "";
    const unidade = selectUnidade ? selectUnidade.value.trim().toUpperCase() : "";
    const ncm = inputNcm ? inputNcm.value.trim() : "";
    const revisado = checkRevisao ? checkRevisao.checked : false;

    if (!codigoFabrica || codigoFabrica.length > 30) {
        exibirAvisoCadastroRapido("Informe um código de fábrica válido (até 30 caracteres).", "erro");
        return;
    }
    if (!nome || nome.length > 150) {
        exibirAvisoCadastroRapido("Informe o nome oficial do produto (até 150 caracteres).", "erro");
        return;
    }
    if (!["KG", "UN", "CX"].includes(unidade)) {
        exibirAvisoCadastroRapido("Selecione uma unidade de medida válida (KG, UN ou CX).", "erro");
        return;
    }
    if (!/^[0-9]{8}$/.test(ncm)) {
        exibirAvisoCadastroRapido("O NCM deve conter exatamente 8 dígitos numéricos.", "erro");
        return;
    }
    if (!revisado) {
        exibirAvisoCadastroRapido("Confirme que revisou o nome oficial e os dados do produto antes de salvar.", "alerta");
        return;
    }

    const codigoOriginalItem = itemPreviaSelecionado ? itemPreviaSelecionado.codigo : null;
    const textoOriginalBotao = btnSalvar ? btnSalvar.textContent : "Confirmar e cadastrar";

    if (btnSalvar) {
        btnSalvar.disabled = true;
        btnSalvar.textContent = "Salvando...";
    }
    exibirAvisoCadastroRapido("Cadastrando produto no catálogo...", "info");

    try {
        const produtoSalvo = await enviarRequisicaoProduto("/produtos", "POST", {
            nome,
            codigoFabrica,
            unidade,
            ncm
        });

        const resultado = atualizarConciliacaoAposSalvarProduto(produtoSalvo, codigoOriginalItem);

        await listarProdutosNaTabela();
        await carregarProdutos();

        fecharModalCadastroRapido();

        if (resultado.codigoAlteradoSemVinculoOriginal) {
            if (resultado.totalAtualizados > 0) {
                exibirAvisoRemessa(
                    `Produto "${produtoSalvo.nome}" cadastrado com o código "${produtoSalvo.codigoFabrica}". Como o código foi alterado em relação ao item clicado ("${codigoOriginalItem}"), apenas os itens de código "${produtoSalvo.codigoFabrica}" foram conciliados.`,
                    "alerta"
                );
            } else {
                exibirAvisoRemessa(
                    `Produto "${produtoSalvo.nome}" cadastrado com o código "${produtoSalvo.codigoFabrica}". O item original da nota ("${codigoOriginalItem}") permaneceu não cadastrado porque o código informado difere do código da nota.`,
                    "alerta"
                );
            }
        } else if (resultado.divergenciaUnidade > 0) {
            exibirAvisoRemessa(
                `Produto "${produtoSalvo.nome}" cadastrado! Como a unidade cadastrada (${produtoSalvo.unidade}) difere da unidade da nota fiscal, o item foi atualizado como "Unidade divergente".`,
                "alerta"
            );
        } else {
            exibirAvisoRemessa(
                `Produto "${produtoSalvo.nome}" cadastrado com sucesso! ${resultado.totalAtualizados} item(ns) da prévia atualizado(s) como Correspondente.`,
                "sucesso"
            );
        }

    } catch (erro) {
        console.error("Erro no cadastro rápido de produto:", erro);
        exibirAvisoCadastroRapido(erro.message || "Não foi possível cadastrar o produto.", "erro");
    } finally {
        if (btnSalvar) {
            btnSalvar.disabled = false;
            btnSalvar.textContent = textoOriginalBotao;
        }
    }
}

function atualizarConciliacaoAposSalvarProduto(produtoSalvo, codigoOriginalClicado = null) {
    if (!produtoSalvo || !Array.isArray(itensPreviaRemessaAtual) || itensPreviaRemessaAtual.length === 0) {
        return {
            totalAtualizados: 0,
            correspondentes: 0,
            divergenciaUnidade: 0,
            codigoAlteradoSemVinculoOriginal: false
        };
    }

    const codigoSalvo = String(produtoSalvo.codigoFabrica ?? "").trim();
    const codigoOriginal = codigoOriginalClicado !== null && codigoOriginalClicado !== undefined
        ? String(codigoOriginalClicado).trim()
        : null;

    let totalAtualizados = 0;
    let correspondentes = 0;
    let divergenciaUnidade = 0;

    if (codigoSalvo !== "") {
        itensPreviaRemessaAtual.forEach(item => {
            const codigoItem = String(item.codigo ?? "").trim();
            if (codigoItem === codigoSalvo) {
                item.produtoId = produtoSalvo.id;
                item.nomeProduto = produtoSalvo.nome;
                item.unidadeCadastrada = produtoSalvo.unidade;

                const unPdf = String(item.unidadePdf ?? "").trim().toUpperCase();
                const unCad = String(produtoSalvo.unidade ?? "").trim().toUpperCase();
                const unidadeCompativel = unPdf !== "" && unCad !== "" && unPdf === unCad;

                if (unidadeCompativel) {
                    item.status = "CORRESPONDENTE";
                    correspondentes++;
                } else {
                    item.status = "DIVERGENCIA_UNIDADE";
                    divergenciaUnidade++;
                }
                totalAtualizados++;
            }
        });
    }

    renderizarTabelaPreviaRemessa(itensPreviaRemessaAtual);
    atualizarIndicadoresPreviaRemessa(itensPreviaRemessaAtual);
    atualizarEstadoBotaoSalvarRemessa();

    const codigoAlteradoSemVinculoOriginal = Boolean(
        codigoOriginal && codigoOriginal !== codigoSalvo
    );

    return {
        totalAtualizados,
        correspondentes,
        divergenciaUnidade,
        codigoAlteradoSemVinculoOriginal
    };
}

function atualizarIndicadoresPreviaRemessa(itens) {
    const total = itens.length;
    const correspondentes = itens.filter(i => i.status === "CORRESPONDENTE").length;
    const divergencias = itens.filter(i => i.status === "DIVERGENCIA_UNIDADE").length;
    const resolvidas = itens.filter(i => i.status === "DIVERGENCIA_RESOLVIDA").length;
    const naoCadastrados = itens.filter(i => i.status === "NAO_CADASTRADO").length;

    const elTotal = document.getElementById("remessa-total-itens");
    const elCorrespondente = document.getElementById("remessa-total-correspondentes");
    const elDivergencia = document.getElementById("remessa-total-divergencias");
    const elResolvida = document.getElementById("remessa-total-resolvidas");
    const elNaoCadastrado = document.getElementById("remessa-total-nao-cadastrados");

    if (elTotal) elTotal.textContent = String(total);
    if (elCorrespondente) elCorrespondente.textContent = String(correspondentes);
    if (elDivergencia) elDivergencia.textContent = String(divergencias);
    if (elResolvida) elResolvida.textContent = String(resolvidas);
    if (elNaoCadastrado) elNaoCadastrado.textContent = String(naoCadastrados);
}

function formatarQuantidadeRemessa(valor) {
    if (valor === null || valor === undefined) return "—";
    const numero = Number(valor);
    if (isNaN(numero)) return String(valor);
    return numero.toLocaleString("pt-BR", {
        minimumFractionDigits: 0,
        maximumFractionDigits: 3
    });
}

// ==================== SALVAMENTO DE REMESSA (FASE 4.4B) ====================

function sugerirDataRecebimentoAtual() {
    const inputData = document.getElementById("remessa-data-recebimento");
    if (inputData && !inputData.value) {
        const hoje = new Date();
        const ano = hoje.getFullYear();
        const mes = String(hoje.getMonth() + 1).padStart(2, "0");
        const dia = String(hoje.getDate()).padStart(2, "0");
        inputData.value = `${ano}-${mes}-${dia}`;
    }
}

function atualizarEstadoBotaoSalvarRemessa() {
    const btnSalvar = document.getElementById("btn-salvar-remessa");
    const motivoEl = document.getElementById("remessa-status-salvar-motivo");
    const inputNumero = document.getElementById("remessa-numero-nf");
    const inputData = document.getElementById("remessa-data-recebimento");

    if (!btnSalvar) return;

    if (salvamentoRemessaEmAndamento) {
        btnSalvar.disabled = true;
        btnSalvar.textContent = "Gravando remessa...";
        if (motivoEl) {
            motivoEl.textContent = "Processando salvamento da remessa no servidor, por favor aguarde...";
            motivoEl.style.color = "#75879c";
        }
        return;
    }

    if (resolucaoDivergenciaEmAndamento) {
        btnSalvar.disabled = true;
        btnSalvar.textContent = "💾 Salvar Remessa";
        if (motivoEl) {
            motivoEl.textContent = "Aguarde a conclusão da atualização de divergência de unidade em andamento...";
            motivoEl.style.color = "#75879c";
        }
        return;
    }

    btnSalvar.textContent = "💾 Salvar Remessa";

    if (estadoPreviaIncertoPorFalhaRede) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = "Ação bloqueada: houve falha de comunicação durante a atualização da prévia. Clique em 'Analisar Nota Fiscal' para recarregar o estado seguro.";
            motivoEl.style.color = "#b91c1c";
        }
        return;
    }

    const total = Array.isArray(itensPreviaRemessaAtual) ? itensPreviaRemessaAtual.length : 0;
    if (total === 0 || !previaIdRemessaAtual) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = "Nenhuma prévia válida ativa para salvamento.";
            motivoEl.style.color = "#75879c";
        }
        return;
    }

    const naoCadastrados = itensPreviaRemessaAtual.filter(i => i.status === "NAO_CADASTRADO").length;
    const divergencias = itensPreviaRemessaAtual.filter(i => i.status === "DIVERGENCIA_UNIDADE").length;
    const correspondentes = itensPreviaRemessaAtual.filter(i => i.status === "CORRESPONDENTE").length;
    const resolvidas = itensPreviaRemessaAtual.filter(i => i.status === "DIVERGENCIA_RESOLVIDA").length;

    const numeroInformado = inputNumero ? inputNumero.value.trim() : "";
    const dataInformada = inputData ? inputData.value.trim() : "";

    if (naoCadastrados > 0) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = `Ação pendente: ${naoCadastrados} item(ns) não localizado(s). Cadastre os produtos pendentes usando o botão '+ Cadastrar'.`;
            motivoEl.style.color = "#b91c1c";
        }
        return;
    }

    if (divergencias > 0) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = `Ação pendente: ${divergencias} item(ns) com divergência de unidade pendente. Resolva as divergências usando o botão 'Resolver divergência'.`;
            motivoEl.style.color = "#b91c1c";
        }
        return;
    }

    const totalValidos = correspondentes + resolvidas;
    if (totalValidos !== total) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = "Ação pendente: nem todos os itens foram conciliados como correspondentes ou tiveram divergência resolvida.";
            motivoEl.style.color = "#b91c1c";
        }
        return;
    }

    if (!numeroInformado) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = "Preenchimento obrigatório: informe o número da NF / remessa para habilitar o salvamento.";
            motivoEl.style.color = "#b91c1c";
        }
        return;
    }

    if (!dataInformada) {
        btnSalvar.disabled = true;
        if (motivoEl) {
            motivoEl.textContent = "Preenchimento obrigatório: informe a data de recebimento da carga.";
            motivoEl.style.color = "#b91c1c";
        }
        return;
    }

    // Todos os critérios de validação atendidos
    btnSalvar.disabled = false;
    if (motivoEl) {
        if (resolvidas > 0) {
            motivoEl.textContent = `✓ Itens conciliados (${correspondentes} correspondente(s), ${resolvidas} divergência(s) resolvida(s)). Pronto para registrar no histórico.`;
        } else {
            motivoEl.textContent = "✓ Todos os produtos conciliados e dados preenchidos. Pronto para registrar no histórico.";
        }
        motivoEl.style.color = "#198754";
    }
}

function abrirModalConfirmarSalvarRemessa() {
    if (salvamentoRemessaEmAndamento || resolucaoDivergenciaEmAndamento || estadoPreviaIncertoPorFalhaRede) return;

    const modal = document.getElementById("modal-confirmar-salvar-remessa");
    const inputNumero = document.getElementById("remessa-numero-nf");
    const inputData = document.getElementById("remessa-data-recebimento");
    const inputOrigem = document.getElementById("remessa-origem");
    const elNumero = document.getElementById("confirmar-remessa-numero");
    const elData = document.getElementById("confirmar-remessa-data");
    const elOrigem = document.getElementById("confirmar-remessa-origem");
    const elTotal = document.getElementById("confirmar-remessa-total-itens");
    const aviso = document.getElementById("aviso-confirmar-salvar");

    if (!modal) return;

    const numero = inputNumero ? inputNumero.value.trim() : "";
    const data = inputData ? inputData.value.trim() : "";
    const origem = inputOrigem && inputOrigem.value.trim() ? inputOrigem.value.trim() : "Não informada";

    if (elNumero) elNumero.textContent = numero || "—";
    if (elData) elData.textContent = data ? formatarData(data) : "—";
    if (elOrigem) elOrigem.textContent = origem;
    if (elTotal) elTotal.textContent = `${itensPreviaRemessaAtual.length} item(ns)`;

    if (aviso) {
        aviso.textContent = "";
        aviso.className = "";
    }

    const btnConfirmar = document.getElementById("btn-confirmar-salvar-definitivo");
    const btnCancelar = document.getElementById("btn-cancelar-confirmar-salvar");
    if (btnConfirmar) {
        btnConfirmar.disabled = false;
        btnConfirmar.textContent = "Sim, Salvar Remessa";
    }
    if (btnCancelar) btnCancelar.disabled = false;

    modal.hidden = false;
    document.body.style.overflow = "hidden";
}

function fecharModalConfirmarSalvarRemessa() {
    const modal = document.getElementById("modal-confirmar-salvar-remessa");
    if (!modal) return;
    modal.hidden = true;
    document.body.style.overflow = "";
}

async function executarSalvarRemessa() {
    if (salvamentoRemessaEmAndamento || resolucaoDivergenciaEmAndamento || estadoPreviaIncertoPorFalhaRede) return;

    const btnConfirmar = document.getElementById("btn-confirmar-salvar-definitivo");
    const btnCancelar = document.getElementById("btn-cancelar-confirmar-salvar");
    const avisoConfirmar = document.getElementById("aviso-confirmar-salvar");
    const inputNumero = document.getElementById("remessa-numero-nf");
    const inputData = document.getElementById("remessa-data-recebimento");
    const inputOrigem = document.getElementById("remessa-origem");
    const inputObservacoes = document.getElementById("remessa-observacoes");

    const numero = inputNumero ? inputNumero.value.trim() : "";
    const dataRecebimento = inputData ? inputData.value.trim() : "";
    const origem = inputOrigem ? inputOrigem.value.trim() : "";
    const observacoes = inputObservacoes ? inputObservacoes.value.trim() : "";

    if (!numero || !dataRecebimento || !previaIdRemessaAtual || itensPreviaRemessaAtual.length === 0) {
        if (avisoConfirmar) {
            avisoConfirmar.textContent = "Dados incompletos para envio da remessa.";
            avisoConfirmar.className = "aviso-erro";
        }
        return;
    }

    salvamentoRemessaEmAndamento = true;
    atualizarEstadoBotaoSalvarRemessa();

    if (btnConfirmar) {
        btnConfirmar.disabled = true;
        btnConfirmar.textContent = "Gravando remessa...";
    }
    if (btnCancelar) btnCancelar.disabled = true;

    if (avisoConfirmar) {
        avisoConfirmar.textContent = "Persistindo remessa e itens de forma atômica no banco de dados...";
        avisoConfirmar.className = "aviso-info";
    }

    try {
        const csrf = await obterTokenCsrfSeguro();

        // Montagem do payload preservando estritamente ordem e ocorrências originais
        const payload = {
            previaId: previaIdRemessaAtual,
            numero: numero,
            dataRecebimento: dataRecebimento,
            origem: origem || null,
            observacoes: observacoes || null,
            itens: itensPreviaRemessaAtual.map(item => ({
                codigoFabrica: String(item.codigo ?? "").trim(),
                produtoId: item.produtoId,
                quantidade: item.quantidade,
                unidade: String(item.unidadePdf ?? "").trim().toUpperCase()
            }))
        };

        const resposta = await fetch("/remessas", {
            method: "POST",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                "Content-Type": "application/json",
                [csrf.headerName]: csrf.token
            },
            body: JSON.stringify(payload)
        });

        const remessaCriada = await processarRespostaJsonApi(
            resposta,
            "Erro ao salvar remessa"
        );

        fecharModalConfirmarSalvarRemessa();
        limparResultadosRemessa();

        const formUpload = document.getElementById("form-previa-remessa");
        if (formUpload) formUpload.reset();

        const msgSucesso = `Remessa #${remessaCriada?.numero ?? numero} salva com sucesso no histórico com status PENDENTE!`;
        exibirAvisoRemessa(msgSucesso, "sucesso");

        const btnAbaHistorico = document.querySelector("[data-aba-remessa='historico-remessas']");
        if (btnAbaHistorico) {
            btnAbaHistorico.click();
        } else {
            carregarHistoricoRemessas();
        }

        const avisoHist = document.getElementById("aviso-historico-remessas");
        if (avisoHist) {
            avisoHist.textContent = msgSucesso;
            avisoHist.className = "aviso-sucesso";
        }

        if (remessaCriada && remessaCriada.id) {
            setTimeout(() => abrirDetalhesRemessa(remessaCriada.id), 350);
        }

    } catch (erro) {
        console.error("Erro ao salvar remessa:", erro);
        if (erro && erro.sessaoExpirada) {
            if (avisoConfirmar) {
                avisoConfirmar.textContent = MENSAGEM_SESSAO_EXPIRADA;
                avisoConfirmar.className = "aviso-erro";
            }
            exibirAvisoRemessa(MENSAGEM_SESSAO_EXPIRADA, "erro");
            return;
        }

        let msgExibicao = erro.message || "Erro desconhecido ao processar salvamento.";
        let tipoAviso = "erro";

        if (isFalhaDeRede(erro)) {
            msgExibicao = "Falha de conexão com o servidor. Consulte a aba 'Histórico de remessas' antes de tentar novamente, pois a gravação pode ter sido confirmada no banco.";
            tipoAviso = "alerta";
        } else if (erro.statusHttp === 409 && !msgExibicao.startsWith("Conflito")) {
            msgExibicao = `Conflito (HTTP 409): ${msgExibicao}`;
        } else if (erro.statusHttp === 403 && !msgExibicao.startsWith("Permissão")) {
            msgExibicao = `Permissão negada (HTTP 403): ${msgExibicao}`;
        } else if (erro.statusHttp === 400 && !msgExibicao.startsWith("Dados")) {
            msgExibicao = `Dados inválidos (HTTP 400): ${msgExibicao}`;
        }

        if (avisoConfirmar) {
            avisoConfirmar.textContent = msgExibicao;
            avisoConfirmar.className = `aviso-${tipoAviso}`;
        }
        exibirAvisoRemessa(msgExibicao, tipoAviso);

    } finally {
        salvamentoRemessaEmAndamento = false;
        if (btnConfirmar) {
            btnConfirmar.disabled = false;
            btnConfirmar.textContent = "Sim, Salvar Remessa";
        }
        if (btnCancelar) btnCancelar.disabled = false;
        atualizarEstadoBotaoSalvarRemessa();
    }
}

// ==================== HISTÓRICO E DETALHES DE REMESSAS ====================

async function carregarHistoricoRemessas() {
    const tbody = document.getElementById("lista-historico-remessas");
    const aviso = document.getElementById("aviso-historico-remessas");

    if (!tbody) return;

    if (aviso) {
        aviso.textContent = "Carregando histórico de remessas...";
        aviso.className = "aviso-info";
    }

    tbody.replaceChildren();

    try {
        const resposta = await fetch("/remessas", {
            credentials: "same-origin",
            headers: { "Accept": "application/json" }
        });

        const remessas = await processarRespostaJsonApi(
            resposta,
            "Erro ao consultar remessas"
        );

        if (!Array.isArray(remessas)) {
            throw new Error("Formato inválido retornado pelo servidor.");
        }

        if (aviso) {
            aviso.textContent = "";
            aviso.className = "";
        }

        if (remessas.length === 0) {
            const tr = document.createElement("tr");
            const td = document.createElement("td");
            td.colSpan = 5;
            td.textContent = "Nenhuma remessa registrada até o momento.";
            td.style.textAlign = "center";
            td.style.color = "#75879c";
            td.style.padding = "24px";
            tr.append(td);
            tbody.replaceChildren(tr);
            return;
        }

        renderizarTabelaHistoricoRemessas(remessas);

    } catch (erro) {
        console.error("Erro ao carregar histórico de remessas:", erro);
        if (aviso) {
            aviso.textContent = erro.message || "Não foi possível carregar as remessas.";
            aviso.className = "aviso-erro";
        }
        tbody.replaceChildren();
    }
}

function renderizarTabelaHistoricoRemessas(remessas) {
    const tbody = document.getElementById("lista-historico-remessas");
    if (!tbody) return;

    tbody.replaceChildren();

    remessas.forEach(remessa => {
        const tr = document.createElement("tr");

        // Número
        const tdNumero = document.createElement("td");
        const strong = document.createElement("strong");
        strong.textContent = remessa.numero ? `#${remessa.numero}` : "—";
        tdNumero.append(strong);

        // Data
        const tdData = document.createElement("td");
        tdData.textContent = formatarData(remessa.data_recebimento);

        // Origem
        const tdOrigem = document.createElement("td");
        tdOrigem.textContent = remessa.origem ?? "—";

        // Status
        const tdStatus = document.createElement("td");
        const badge = document.createElement("span");
        badge.className = "badge-status";
        const statusTexto = remessa.status ?? "PENDENTE";

        if (statusTexto === "ATIVA" || statusTexto === "CONCLUIDA") {
            badge.classList.add("badge-status-correspondente");
        } else {
            badge.classList.add("badge-status-divergencia");
        }
        badge.textContent = statusTexto;
        tdStatus.append(badge);

        // Ações
        const tdAcoes = document.createElement("td");
        const containerAcoes = document.createElement("div");
        containerAcoes.className = "acoes-historico-remessa";

        const btnDetalhes = document.createElement("button");
        btnDetalhes.type = "button";
        btnDetalhes.className = "btn-ver-detalhes";
        btnDetalhes.textContent = "Ver detalhes";
        btnDetalhes.addEventListener("click", () => abrirDetalhesRemessa(remessa.id));
        containerAcoes.append(btnDetalhes);

        if (statusTexto === "PENDENTE") {
            const btnConferir = document.createElement("button");
            btnConferir.type = "button";
            btnConferir.className = "btn-conferir-entrada";
            btnConferir.textContent = "Conferir entrada";
            btnConferir.addEventListener("click", () => abrirModalConferirEntrada(remessa.id));
            containerAcoes.append(btnConferir);
        }

        tdAcoes.append(containerAcoes);

        tr.append(tdNumero, tdData, tdOrigem, tdStatus, tdAcoes);
        tbody.append(tr);
    });
}

async function abrirDetalhesRemessa(id) {
    const modal = document.getElementById("modal-detalhes-remessa");
    const titulo = document.getElementById("modal-detalhes-titulo");
    const subtitulo = document.getElementById("modal-detalhes-subtitulo");
    const infoContainer = document.getElementById("modal-detalhes-info");
    const aviso = document.getElementById("aviso-detalhes-remessa");
    const tbody = document.getElementById("lista-detalhes-itens");

    if (!modal) return;

    modal.hidden = false;
    document.body.style.overflow = "hidden";

    if (titulo) titulo.textContent = "Carregando remessa...";
    if (subtitulo) subtitulo.textContent = "Por favor, aguarde";
    if (infoContainer) infoContainer.replaceChildren();
    if (tbody) tbody.replaceChildren();
    if (aviso) {
        aviso.textContent = "Carregando produtos da remessa...";
        aviso.className = "aviso-info";
    }

    try {
        const resposta = await fetch(`/remessas/${id}`, {
            credentials: "same-origin",
            headers: { "Accept": "application/json" }
        });

        if (resposta.status === 404) {
            throw new Error("Remessa não encontrada no sistema.");
        }

        const remessa = await processarRespostaJsonApi(
            resposta,
            "Erro ao obter detalhes da remessa"
        );

        if (aviso) {
            aviso.textContent = "";
            aviso.className = "";
        }

        if (titulo) titulo.textContent = `Remessa #${remessa.numero ?? id}`;
        if (subtitulo) subtitulo.textContent = `Recebida em ${formatarData(remessa.data_recebimento)}`;

        // Metadados
        if (infoContainer) {
            infoContainer.replaceChildren();

            const criarMeta = (label, valor) => {
                const div = document.createElement("div");
                div.className = "meta-item";
                const span = document.createElement("span");
                span.textContent = label;
                const strong = document.createElement("strong");
                strong.textContent = valor ?? "—";
                div.append(span, strong);
                return div;
            };

            infoContainer.append(
                criarMeta("Origem / Fornecedor", remessa.origem),
                criarMeta("Data de Recebimento", formatarData(remessa.data_recebimento)),
                criarMeta("Status", remessa.status),
                criarMeta("Observações", remessa.observacoes)
            );
        }

        // Itens
        if (tbody) {
            tbody.replaceChildren();

            const itens = Array.isArray(remessa.itens) ? remessa.itens : [];

            if (itens.length === 0) {
                const tr = document.createElement("tr");
                const td = document.createElement("td");
                td.colSpan = 6;
                td.textContent = "Nenhum produto registrado para esta remessa.";
                td.style.textAlign = "center";
                td.style.color = "#75879c";
                td.style.padding = "20px";
                tr.append(td);
                tbody.append(tr);
            } else {
                itens.forEach(item => {
                    const tr = document.createElement("tr");

                    const tdCod = document.createElement("td");
                    tdCod.textContent = item.codigo_fabrica ?? "—";

                    const tdNome = document.createElement("td");
                    const spanNome = document.createElement("span");
                    spanNome.textContent = item.produto_nome ?? "—";
                    tdNome.append(spanNome);

                    // Auditoria de divergência resolvida (Fase 4.9C)
                    const divergenciaResolvida = item.divergencia_resolvida === true || item.divergencia_resolvida === 1;
                    if (divergenciaResolvida) {
                        const blocoAuditoria = document.createElement("div");
                        blocoAuditoria.className = "item-detalhes-auditoria-resolucao";

                        const rotuloAuditoria = document.createElement("strong");
                        rotuloAuditoria.textContent = "Divergência de unidade resolvida manualmente:";
                        blocoAuditoria.append(rotuloAuditoria);

                        if (item.justificativa_divergencia) {
                            const pJustificativa = document.createElement("div");
                            pJustificativa.textContent = `"${item.justificativa_divergencia}"`;
                            blocoAuditoria.append(pJustificativa);
                        }

                        const metaAuditoria = document.createElement("div");
                        metaAuditoria.className = "auditoria-autor-data";
                        const autor = item.divergencia_resolvida_por || "Não registrado";
                        const dataResolucao = item.data_resolucao_divergencia
                            ? formatarDataHora(item.data_resolucao_divergencia)
                            : "Data não registrada";
                        metaAuditoria.textContent = `Resolvido por: ${autor} em ${dataResolucao}`;
                        blocoAuditoria.append(metaAuditoria);

                        tdNome.append(blocoAuditoria);
                    }

                    const tdQtd = document.createElement("td");
                    tdQtd.textContent = formatarQuantidadeRemessa(item.quantidade);

                    const tdUn = document.createElement("td");
                    if (divergenciaResolvida && item.unidade_original_nf) {
                        const unContainer = document.createElement("div");
                        unContainer.className = "item-unidade-resolvida-container";
                        const unInterna = document.createElement("strong");
                        unInterna.textContent = item.unidade ?? "—";
                        const unFiscal = document.createElement("span");
                        unFiscal.className = "item-unidade-original-sub";
                        unFiscal.textContent = `(NF: ${item.unidade_original_nf})`;
                        unContainer.append(unInterna, unFiscal);
                        tdUn.append(unContainer);
                    } else {
                        tdUn.textContent = item.unidade ?? "—";
                    }

                    const tdLote = document.createElement("td");
                    const tdValidade = document.createElement("td");
                    const lotesItem = Array.isArray(item.lotes) ? item.lotes : [];

                    if (lotesItem.length === 1) {
                        const unicoLote = lotesItem[0];
                        tdLote.textContent = unicoLote.numero_lote ?? unicoLote.numeroLote ?? "—";
                        tdValidade.textContent = formatarData(unicoLote.data_validade ?? unicoLote.dataValidade);
                    } else if (lotesItem.length > 1) {
                        const divLotes = document.createElement("div");
                        divLotes.className = "lista-lotes-detalhe";
                        const divValidades = document.createElement("div");
                        divValidades.className = "lista-lotes-detalhe";

                        lotesItem.forEach(l => {
                            const numLote = l.numero_lote ?? l.numeroLote ?? "—";
                            const qtdLote = formatarQuantidadeRemessa(l.quantidade);
                            const unItem = item.unidade ?? "";
                            const spanLote = document.createElement("span");
                            spanLote.className = "item-lote-detalhe";
                            spanLote.textContent = `${numLote} (${qtdLote} ${unItem})`.trim();
                            divLotes.append(spanLote);

                            const spanVal = document.createElement("span");
                            spanVal.className = "item-lote-detalhe";
                            spanVal.textContent = formatarData(l.data_validade ?? l.dataValidade);
                            divValidades.append(spanVal);
                        });

                        tdLote.append(divLotes);
                        tdValidade.append(divValidades);
                    } else {
                        tdLote.textContent = item.lote ?? "—";
                        tdValidade.textContent = formatarData(item.validade);
                    }

                    tr.append(tdCod, tdNome, tdQtd, tdUn, tdLote, tdValidade);
                    tbody.append(tr);
                });
            }
        }

    } catch (erro) {
        console.error("Erro ao carregar detalhes:", erro);
        if (titulo) titulo.textContent = "Erro na consulta";
        if (subtitulo) subtitulo.textContent = "";
        if (aviso) {
            aviso.textContent = erro.message || "Não foi possível carregar os detalhes da remessa.";
            aviso.className = "aviso-erro";
        }
    }
}

// ==================== FASE 5: CONFERÊNCIA FÍSICA E ENTRADA NO ESTOQUE ====================

function converterParaMilesimosExatos(valorStrOuNum) {
    if (valorStrOuNum === null || valorStrOuNum === undefined) return null;
    const str = String(valorStrOuNum).trim().replace(",", ".");
    if (!/^\d+(\.\d{1,3})?$/.test(str)) {
        return null;
    }
    const partes = str.split(".");
    const inteiros = parseInt(partes[0], 10);
    const decimaisStr = (partes[1] || "").padEnd(3, "0");
    const decimais = parseInt(decimaisStr, 10);
    return inteiros * 1000 + decimais;
}

function formatarMilesimosComoDecimalString(milesimos) {
    const sinal = milesimos < 0 ? "-" : "";
    const abs = Math.abs(milesimos);
    const inteiros = Math.floor(abs / 1000);
    const decimais = String(abs % 1000).padStart(3, "0");
    return `${sinal}${inteiros}.${decimais}`;
}

function exibirAvisoConferirEntrada(mensagem, tipo = "erro") {
    const aviso = document.getElementById("aviso-conferir-entrada");
    if (!aviso) return;
    aviso.textContent = mensagem;
    aviso.className = `aviso-${tipo}`;
}

function limparAvisoConferirEntrada() {
    const aviso = document.getElementById("aviso-conferir-entrada");
    if (!aviso) return;
    aviso.textContent = "";
    aviso.className = "";
}

async function abrirModalConferirEntrada(remessaId) {
    if (conferenciaEntradaEmAndamento) return;

    const modal = document.getElementById("modal-conferir-entrada-remessa");
    const titulo = document.getElementById("modal-conferir-entrada-titulo");
    const subtitulo = document.getElementById("modal-conferir-entrada-subtitulo");
    const resumoContainer = document.getElementById("modal-conferir-entrada-resumo");
    const listaContainer = document.getElementById("lista-itens-conferir-entrada");
    const btnConfirmar = document.getElementById("btn-confirmar-entrada-estoque");
    const statusValidacao = document.getElementById("status-validacao-conferencia");

    if (!modal || !listaContainer) return;

    remessaEmConferencia = null;
    limparAvisoConferirEntrada();
    listaContainer.replaceChildren();
    if (resumoContainer) resumoContainer.replaceChildren();

    if (titulo) titulo.textContent = "Carregando remessa para conferência...";
    if (subtitulo) subtitulo.textContent = "Aguarde enquanto os itens da nota são carregados.";
    if (btnConfirmar) {
        btnConfirmar.disabled = true;
        btnConfirmar.textContent = "Confirmar Entrada no Estoque";
    }
    if (statusValidacao) {
        statusValidacao.textContent = "Carregando itens da remessa...";
        statusValidacao.classList.remove("conferencia-pronta");
    }

    modal.hidden = false;
    document.body.style.overflow = "hidden";

    try {
        const resposta = await fetch(`/remessas/${remessaId}`, {
            credentials: "same-origin",
            headers: { "Accept": "application/json" }
        });

        if (resposta.status === 404) {
            throw new Error("Remessa não encontrada no sistema.");
        }

        const remessa = await processarRespostaJsonApi(
            resposta,
            "Erro ao carregar itens da remessa para conferência"
        );

        const statusAtual = String(remessa.status ?? "PENDENTE").toUpperCase();
        if (statusAtual !== "PENDENTE") {
            exibirAvisoConferirEntrada(`Esta remessa já foi conferida (status atual: ${statusAtual}).`, "alerta");
            if (statusValidacao) {
                statusValidacao.textContent = `A remessa #${remessa.numero ?? remessaId} não está mais pendente.`;
            }
            return;
        }

        const itensOriginais = Array.isArray(remessa.itens) ? remessa.itens : [];
        if (itensOriginais.length === 0) {
            exibirAvisoConferirEntrada("Esta remessa não possui itens cadastrados para conferência.", "erro");
            return;
        }

        remessaEmConferencia = {
            id: remessa.id,
            numero: remessa.numero,
            data_recebimento: remessa.data_recebimento,
            origem: remessa.origem,
            status: remessa.status,
            itens: itensOriginais.map(item => {
                const qtdNum = Number(item.quantidade);
                const qtdPadrao = !isNaN(qtdNum) ? qtdNum.toFixed(3) : String(item.quantidade ?? "0.000");
                const milesimosEsperados = converterParaMilesimosExatos(qtdPadrao) ?? Math.round(qtdNum * 1000);
                return {
                    id: item.id,
                    produto_id: item.produto_id,
                    codigo_fabrica: item.codigo_fabrica,
                    ordem_item_nf: item.ordem_item_nf,
                    produto_nome: item.produto_nome,
                    quantidade: item.quantidade,
                    milesimosEsperados: milesimosEsperados,
                    unidade: item.unidade,
                    unidade_original_nf: item.unidade_original_nf,
                    divergencia_resolvida: item.divergencia_resolvida === true || item.divergencia_resolvida === 1,
                    lotesForm: [
                        {
                            numeroLote: "",
                            dataValidade: "",
                            quantidade: formatarMilesimosComoDecimalString(milesimosEsperados)
                        }
                    ]
                };
            })
        };

        if (titulo) titulo.textContent = `Conferir Entrada — Remessa #${remessa.numero ?? remessa.id}`;
        if (subtitulo) subtitulo.textContent = "Informe os lotes físicos, datas de validade e quantidades de cada produto.";

        if (resumoContainer) {
            const criarMeta = (label, valor) => {
                const div = document.createElement("div");
                div.className = "meta-item";
                const span = document.createElement("span");
                span.textContent = label;
                const strong = document.createElement("strong");
                strong.textContent = valor ?? "—";
                div.append(span, strong);
                return div;
            };
            resumoContainer.append(
                criarMeta("Remessa / NF", `#${remessa.numero ?? remessa.id}`),
                criarMeta("Data de Recebimento", formatarData(remessa.data_recebimento)),
                criarMeta("Origem / Fornecedor", remessa.origem || "Não informada"),
                criarMeta("Total de Produtos", `${remessaEmConferencia.itens.length} item(ns)`)
            );
        }

        renderizarItensModalConferencia();
        recalcularEValidarConferenciaEntrada();

    } catch (erro) {
        console.error("Erro ao abrir conferência de entrada:", erro);
        exibirAvisoConferirEntrada(erro.message || "Não foi possível carregar a remessa para conferência.", "erro");
    }
}

function fecharModalConferirEntrada() {
    const modal = document.getElementById("modal-conferir-entrada-remessa");
    const listaContainer = document.getElementById("lista-itens-conferir-entrada");
    if (listaContainer) listaContainer.replaceChildren();
    limparAvisoConferirEntrada();
    remessaEmConferencia = null;
    if (modal) modal.hidden = true;
    document.body.style.overflow = "";
}

function renderizarItensModalConferencia() {
    const listaContainer = document.getElementById("lista-itens-conferir-entrada");
    if (!listaContainer || !remessaEmConferencia) return;

    listaContainer.replaceChildren();

    remessaEmConferencia.itens.forEach((item, itemIndex) => {
        const card = document.createElement("div");
        card.className = "card-item-conferencia";
        card.dataset.itemIndex = String(itemIndex);

        const cabecalho = document.createElement("div");
        cabecalho.className = "cabecalho-item-conferencia";

        const divTitulo = document.createElement("div");
        divTitulo.className = "titulo-item-conferencia";
        const strongTitulo = document.createElement("strong");
        const prefixoOrdem = item.ordem_item_nf ? `#${item.ordem_item_nf} ` : "";
        strongTitulo.textContent = `${prefixoOrdem}[Cód. ${item.codigo_fabrica ?? "—"}] ${item.produto_nome ?? "Produto"}`;
        divTitulo.append(strongTitulo);

        const divSub = document.createElement("div");
        divSub.className = "subtitulo-item-conferencia";
        let textoSub = `Quantidade conciliada na remessa: ${formatarQuantidadeRemessa(item.quantidade)} ${item.unidade ?? ""}`;
        if (item.divergencia_resolvida && item.unidade_original_nf) {
            textoSub += ` (Unidade NF: ${item.unidade_original_nf} → Adotada: ${item.unidade})`;
        }
        divSub.textContent = textoSub;
        divTitulo.append(divSub);

        const controlesTopo = document.createElement("div");
        controlesTopo.className = "controles-topo-item-conferencia";

        const badgeSoma = document.createElement("span");
        badgeSoma.className = "indicador-soma-lotes";
        badgeSoma.id = `indicador-soma-item-${itemIndex}`;

        const btnAddLote = document.createElement("button");
        btnAddLote.type = "button";
        btnAddLote.className = "btn-adicionar-lote-item";
        btnAddLote.textContent = "+ Adicionar lote";
        btnAddLote.addEventListener("click", () => adicionarLoteConferenciaItem(itemIndex));

        controlesTopo.append(badgeSoma, btnAddLote);
        cabecalho.append(divTitulo, controlesTopo);
        card.append(cabecalho);

        const lotesContainer = document.createElement("div");
        lotesContainer.className = "lotes-item-container";

        item.lotesForm.forEach((lote, loteIndex) => {
            const linhaLote = document.createElement("div");
            linhaLote.className = "linha-lote-conferencia";

            // Campo Número do Lote
            const grupoNumero = document.createElement("div");
            grupoNumero.className = "campo-lote-grupo";
            const labelNumero = document.createElement("label");
            labelNumero.textContent = `Lote #${loteIndex + 1} — Número do lote *`;
            const inputNumero = document.createElement("input");
            inputNumero.type = "text";
            inputNumero.maxLength = 50;
            inputNumero.required = true;
            inputNumero.placeholder = "Ex: LOTE-2026-A";
            inputNumero.value = lote.numeroLote;
            inputNumero.dataset.campoLote = "numeroLote";
            inputNumero.dataset.itemIndex = String(itemIndex);
            inputNumero.dataset.loteIndex = String(loteIndex);
            inputNumero.addEventListener("input", (e) => {
                item.lotesForm[loteIndex].numeroLote = e.target.value;
                recalcularEValidarConferenciaEntrada();
            });
            grupoNumero.append(labelNumero, inputNumero);

            // Campo Data de Validade
            const grupoValidade = document.createElement("div");
            grupoValidade.className = "campo-lote-grupo";
            const labelValidade = document.createElement("label");
            labelValidade.textContent = "Data de validade *";
            const inputValidade = document.createElement("input");
            inputValidade.type = "date";
            inputValidade.required = true;
            inputValidade.value = lote.dataValidade;
            inputValidade.dataset.campoLote = "dataValidade";
            inputValidade.dataset.itemIndex = String(itemIndex);
            inputValidade.dataset.loteIndex = String(loteIndex);
            inputValidade.addEventListener("input", (e) => {
                item.lotesForm[loteIndex].dataValidade = e.target.value;
                recalcularEValidarConferenciaEntrada();
            });
            grupoValidade.append(labelValidade, inputValidade);

            // Campo Quantidade do Lote
            const grupoQtd = document.createElement("div");
            grupoQtd.className = "campo-lote-grupo";
            const labelQtd = document.createElement("label");
            labelQtd.textContent = `Quantidade (${item.unidade ?? ""}) *`;
            const inputQtd = document.createElement("input");
            inputQtd.type = "number";
            inputQtd.step = "0.001";
            inputQtd.min = "0.001";
            inputQtd.required = true;
            inputQtd.value = lote.quantidade;
            inputQtd.dataset.campoLote = "quantidade";
            inputQtd.dataset.itemIndex = String(itemIndex);
            inputQtd.dataset.loteIndex = String(loteIndex);
            inputQtd.addEventListener("input", (e) => {
                item.lotesForm[loteIndex].quantidade = e.target.value;
                recalcularEValidarConferenciaEntrada();
            });
            grupoQtd.append(labelQtd, inputQtd);

            // Botão Remover Lote
            const btnRemover = document.createElement("button");
            btnRemover.type = "button";
            btnRemover.className = "btn-remover-lote-item";
            btnRemover.textContent = "Remover";
            btnRemover.disabled = item.lotesForm.length <= 1;
            btnRemover.addEventListener("click", () => removerLoteConferenciaItem(itemIndex, loteIndex));

            linhaLote.append(grupoNumero, grupoValidade, grupoQtd, btnRemover);
            lotesContainer.append(linhaLote);
        });

        card.append(lotesContainer);
        listaContainer.append(card);
    });
}

function adicionarLoteConferenciaItem(itemIndex) {
    if (!remessaEmConferencia || conferenciaEntradaEmAndamento) return;
    const item = remessaEmConferencia.itens[itemIndex];
    if (!item) return;

    let somaAtualMilesimos = 0;
    item.lotesForm.forEach(l => {
        const m = converterParaMilesimosExatos(l.quantidade);
        if (m !== null && m > 0) {
            somaAtualMilesimos += m;
        }
    });

    const restanteMilesimos = item.milesimosEsperados - somaAtualMilesimos;
    const qtdSugerida = restanteMilesimos > 0
        ? formatarMilesimosComoDecimalString(restanteMilesimos)
        : "";

    item.lotesForm.push({
        numeroLote: "",
        dataValidade: "",
        quantidade: qtdSugerida
    });

    renderizarItensModalConferencia();
    recalcularEValidarConferenciaEntrada();
}

function removerLoteConferenciaItem(itemIndex, loteIndex) {
    if (!remessaEmConferencia || conferenciaEntradaEmAndamento) return;
    const item = remessaEmConferencia.itens[itemIndex];
    if (!item || item.lotesForm.length <= 1) return;

    item.lotesForm.splice(loteIndex, 1);
    renderizarItensModalConferencia();
    recalcularEValidarConferenciaEntrada();
}

function recalcularEValidarConferenciaEntrada() {
    const btnConfirmar = document.getElementById("btn-confirmar-entrada-estoque");
    const statusValidacao = document.getElementById("status-validacao-conferencia");

    if (!remessaEmConferencia || !Array.isArray(remessaEmConferencia.itens) || remessaEmConferencia.itens.length === 0) {
        if (btnConfirmar) btnConfirmar.disabled = true;
        return false;
    }

    let todosItensValidos = true;
    let mensagemPendenciaGlobal = "";

    remessaEmConferencia.itens.forEach((item, itemIndex) => {
        const badgeSoma = document.getElementById(`indicador-soma-item-${itemIndex}`);
        const card = document.querySelector(`.card-item-conferencia[data-item-index="${itemIndex}"]`);

        let somaMilesimos = 0;
        let camposLotesCompletos = true;
        let loteDuplicado = false;
        let escalaOuValorInvalido = false;
        const numerosVistos = new Set();

        item.lotesForm.forEach(lote => {
            const num = String(lote.numeroLote ?? "").trim();
            const val = String(lote.dataValidade ?? "").trim();
            const qtdStr = String(lote.quantidade ?? "").trim();

            if (!num || num.length > 50 || !val) {
                camposLotesCompletos = false;
            } else {
                const chave = num.toUpperCase();
                if (numerosVistos.has(chave)) {
                    loteDuplicado = true;
                }
                numerosVistos.add(chave);
            }

            const milesimos = converterParaMilesimosExatos(qtdStr);
            if (milesimos === null || milesimos <= 0) {
                escalaOuValorInvalido = true;
            } else {
                somaMilesimos += milesimos;
            }
        });

        const somaIgual = somaMilesimos === item.milesimosEsperados;
        const itemValido = camposLotesCompletos && !loteDuplicado && !escalaOuValorInvalido && somaIgual;

        const somaFormatada = formatarQuantidadeRemessa(somaMilesimos / 1000);
        const esperadaFormatada = formatarQuantidadeRemessa(item.milesimosEsperados / 1000);
        const un = item.unidade ?? "";

        if (badgeSoma) {
            badgeSoma.className = "indicador-soma-lotes";
            if (loteDuplicado) {
                badgeSoma.classList.add("soma-erro");
                badgeSoma.textContent = "Lote duplicado neste item";
            } else if (escalaOuValorInvalido) {
                badgeSoma.classList.add("soma-erro");
                badgeSoma.textContent = `Qtd inválida (${somaFormatada} / ${esperadaFormatada} ${un})`;
            } else if (!somaIgual) {
                badgeSoma.classList.add("soma-erro");
                badgeSoma.textContent = `Soma: ${somaFormatada} / ${esperadaFormatada} ${un} (Divergente)`;
            } else if (!camposLotesCompletos) {
                badgeSoma.classList.add("soma-pendente");
                badgeSoma.textContent = `Soma: ${somaFormatada} / ${esperadaFormatada} ${un} (Informe lote/validade)`;
            } else {
                badgeSoma.classList.add("soma-ok");
                badgeSoma.textContent = `✓ Soma: ${somaFormatada} / ${esperadaFormatada} ${un}`;
            }
        }

        if (card) {
            card.classList.toggle("item-conferencia-valido", itemValido);
            card.classList.toggle("item-conferencia-pendente", !itemValido);
        }

        if (!itemValido) {
            todosItensValidos = false;
            if (!mensagemPendenciaGlobal) {
                const cod = item.codigo_fabrica ?? `#${itemIndex + 1}`;
                if (loteDuplicado) {
                    mensagemPendenciaGlobal = `Item ${cod}: existem números de lote repetidos no mesmo produto.`;
                } else if (escalaOuValorInvalido) {
                    mensagemPendenciaGlobal = `Item ${cod}: informe quantidades maiores que zero com até 3 casas decimais.`;
                } else if (!somaIgual) {
                    mensagemPendenciaGlobal = `Item ${cod}: a soma dos lotes (${somaFormatada} ${un}) deve ser exatamente igual a ${esperadaFormatada} ${un}.`;
                } else {
                    mensagemPendenciaGlobal = `Item ${cod}: preencha o número do lote e a data de validade em todos os lotes.`;
                }
            }
        }
    });

    if (btnConfirmar) {
        btnConfirmar.disabled = !todosItensValidos || conferenciaEntradaEmAndamento;
    }

    if (statusValidacao) {
        if (todosItensValidos) {
            const totalLotes = remessaEmConferencia.itens.reduce((acc, i) => acc + i.lotesForm.length, 0);
            statusValidacao.textContent = `✓ Todos os ${remessaEmConferencia.itens.length} itens e ${totalLotes} lote(s) estão validados e prontos para entrada no estoque.`;
            statusValidacao.classList.add("conferencia-pronta");
        } else {
            statusValidacao.textContent = mensagemPendenciaGlobal || "Preencha corretamente todos os lotes para confirmar a entrada.";
            statusValidacao.classList.remove("conferencia-pronta");
        }
    }

    return todosItensValidos;
}

async function submeterConferenciaEntrada(event) {
    event.preventDefault();

    if (conferenciaEntradaEmAndamento || !remessaEmConferencia) return;

    if (!recalcularEValidarConferenciaEntrada()) {
        exibirAvisoConferirEntrada("Corrija as pendências dos lotes antes de confirmar a entrada no estoque.", "alerta");
        return;
    }

    const btnConfirmar = document.getElementById("btn-confirmar-entrada-estoque");
    const btnCancelar = document.getElementById("btn-cancelar-conferir-entrada");
    const remessaId = remessaEmConferencia.id;
    const numeroRemessa = remessaEmConferencia.numero ?? remessaId;

    const payload = {
        itens: remessaEmConferencia.itens.map(item => ({
            itemRemessaId: item.id,
            lotes: item.lotesForm.map(lote => {
                const milesimos = converterParaMilesimosExatos(lote.quantidade);
                return {
                    numeroLote: String(lote.numeroLote ?? "").trim(),
                    dataValidade: String(lote.dataValidade ?? "").trim(),
                    quantidade: Number(formatarMilesimosComoDecimalString(milesimos))
                };
            })
        }))
    };

    conferenciaEntradaEmAndamento = true;
    if (btnConfirmar) {
        btnConfirmar.disabled = true;
        btnConfirmar.textContent = "Registrando entrada no estoque...";
    }
    if (btnCancelar) btnCancelar.disabled = true;
    exibirAvisoConferirEntrada("Registrando lotes e movimentações de entrada de forma atômica...", "info");

    try {
        const csrf = await obterTokenCsrfSeguro();

        const resposta = await fetch(`/remessas/${remessaId}/conferir-entrada`, {
            method: "POST",
            credentials: "same-origin",
            headers: {
                "Accept": "application/json",
                "Content-Type": "application/json",
                [csrf.headerName]: csrf.token
            },
            body: JSON.stringify(payload)
        });

        const resultado = await processarRespostaJsonApi(
            resposta,
            "Erro ao confirmar entrada física da remessa"
        );

        fecharModalConferirEntrada();

        await carregarHistoricoRemessas();
        await carregarEstoque();

        const totalLotes = resultado?.totalLotes ?? resultado?.total_lotes ?? "";
        const msgSucesso = `Entrada física da Remessa #${resultado?.numero ?? numeroRemessa} confirmada com sucesso! Status atualizado para CONCLUIDA e ${totalLotes} lote(s) creditado(s) no estoque.`;

        const avisoHist = document.getElementById("aviso-historico-remessas");
        if (avisoHist) {
            avisoHist.textContent = msgSucesso;
            avisoHist.className = "aviso-sucesso";
        }
        exibirAvisoRemessa(msgSucesso, "sucesso");

        setTimeout(() => abrirDetalhesRemessa(remessaId), 300);

    } catch (erro) {
        console.error("Erro ao confirmar entrada no estoque:", erro);
        if (erro && erro.sessaoExpirada) {
            exibirAvisoConferirEntrada(MENSAGEM_SESSAO_EXPIRADA, "erro");
            return;
        }

        let msg = erro.message || "Não foi possível confirmar a entrada no estoque.";
        if (isFalhaDeRede(erro)) {
            msg = "Falha de conexão com o servidor. Verifique o Histórico de Remessas e a aba Estoque antes de tentar novamente.";
        } else if (erro.statusHttp === 409 && !msg.startsWith("Conflito")) {
            msg = `Conflito (HTTP 409): ${msg}`;
        } else if (erro.statusHttp === 400 && !msg.startsWith("Dados")) {
            msg = `Validação recusada (HTTP 400): ${msg}`;
        }
        exibirAvisoConferirEntrada(msg, "erro");

    } finally {
        conferenciaEntradaEmAndamento = false;
        if (btnConfirmar) {
            btnConfirmar.textContent = "Confirmar Entrada no Estoque";
        }
        if (btnCancelar) btnCancelar.disabled = false;
        if (remessaEmConferencia) {
            recalcularEValidarConferenciaEntrada();
        }
    }
}

function fecharModalDetalhes() {
    const modal = document.getElementById("modal-detalhes-remessa");
    if (modal) {
        modal.hidden = true;
    }
    document.body.style.overflow = "";
}

function formatarData(dataStr) {
    if (!dataStr) return "—";
    const partes = String(dataStr).split("T")[0].split("-");
    if (partes.length === 3) {
        return `${partes[2]}/${partes[1]}/${partes[0]}`;
    }
    return String(dataStr);
}

function formatarDataHora(dataStr) {
    if (!dataStr) return "—";
    try {
        const d = new Date(dataStr);
        if (isNaN(d.getTime())) return String(dataStr);
        return d.toLocaleString("pt-BR", {
            day: "2-digit",
            month: "2-digit",
            year: "numeric",
            hour: "2-digit",
            minute: "2-digit"
        });
    } catch (_) {
        return String(dataStr);
    }
}
