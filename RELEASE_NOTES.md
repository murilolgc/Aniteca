Aniteca 0.25.1

- Sites com o botão "não sou robô" (como o MangaDash): o app abre a página para você tocar uma vez e reaproveita a liberação.

Aniteca 0.25.0

- Bloqueio permanente de conteúdo sexual envolvendo menores, inclusive desenhado: sem opção para desligar. Sites e itens bloqueados saem da biblioteca, do histórico, dos downloads e da nuvem.

- Correção: filmes e outros conteúdos de um episódio só, em que a página tem apenas o botão "Assistir", agora abrem: o app entra na página do player.

Aniteca 0.24.7

- Busca e abertura de itens usam todas as camadas (HTML, página montada no navegador invisível e barra de pesquisa do site). A busca fica mais lenta.
- Ao tocar em "↩ App" depois de um conteúdo não encontrado, o app tenta de novo na página que você deixou aberta.
- Vídeo ou conteúdo não encontrado sobe para a nuvem toda vez, para análise.

Aniteca 0.24.6

- Correção: no site de vídeos com lives e anúncios no meio da lista, o app junta todos os leitores, deixa lives e anúncios de fora, mantém os "assistidos" e usa o navegador invisível quando a lista vem curta (também na busca pela barra do site).
- Novo: um link que já está na sua nuvem é reaproveitado; cópias repetidas da mesma conta são juntadas e apagadas.
- Novo: a estrutura das páginas lidas (só o formato, sem textos nem busca) sobe para a nuvem quando é novidade, para corrigir falhas.
- Correção: os diagnósticos não chegavam à nuvem (falta de permissão e formato recusado).
- Correção: bibliotecas com mais de 1.000 itens agora são lidas inteiras e enviadas em lotes.

Aniteca 0.24.5

- Correção: sites com portão de idade ou botão "Habilitar conteúdo adulto" (quando o +18 está liberado no app): o navegador invisível confirma o botão uma vez e lê o conteúdo.
- Correção: páginas com "Verificação de segurança" ou "Carregando 43%" agora esperam o site terminar (até cerca de 30 segundos) em vez de ler a página de espera.
- Melhoria: a busca pelo navegador invisível abre a página onde fica o campo de busca do site (ex.: a lista de mangás) e reconhece mais campos ("Digite o nome...").

Aniteca 0.24.4

- Correção: obras com grade de miniaturas numeradas (1, 2, 3...) agora usam essa grade como lista de páginas, em vez dos recomendados de baixo; se a página diz o total ("Pages 17") e mostra menos, o app clica em "Load more / View all" e relê.
- Correção: visualizadores com tira de miniaturas numeradas passam a trazer as páginas; miniaturas do Drupal (/styles/.../public/) viram o arquivo original.
- Correção: a mesma imagem em cópias (miniatura, original, versão sem JavaScript) conta uma vez só; seção "More:" e anúncios de botão ("Upload photo", "Chat now"...) saem da leitura.

Aniteca 0.24.3

- Correção: listas montadas aos poucos (só os cartões de cima já têm imagem) agora trazem todos os itens: o app lê todo link de vídeo da página, com título do atributo ou do próprio endereço. Antes só entravam os cartões que já tinham imagem (por isso 5 ou 12 itens).
- Correção: cartões marcados como "assistido", "ao vivo" ou "carregando" não são mais tratados como moldes diferentes.
- Novo: sites que só criam o player depois de clicar em "STREAM A/B", "Servidor 2" etc.: o app clica um por vez em segundo plano (anúncios e janelas extras ficam bloqueados; se o 1º clique só abre anúncio, clica de novo), junta os players achados e toca o primeiro que funcionar.
- Melhoria: falhas ao achar vídeo sobem para a nuvem para análise.

Aniteca 0.24.2

- Melhoria: quando uma lista de resultados vem curta, o app manda para a nuvem a estrutura da página (moldes de cartão que se repetem, scripts, imagens; nenhum texto de conteúdo) para a causa poder ser analisada.

Aniteca 0.24.1

- Correção: "Ver mais / Ver tudo / Carregar mais / Show more / View all" e variantes (botões e links de JavaScript, classes load-more, view-all...) agora são clicados; o navegador invisível ganhou tamanho de tela, então botões e imagens preguiçosas passam a existir de verdade.
- Correção: listas curtas e sem "próxima página" (rolagem infinita) são relidas com o navegador invisível; um site de vídeos adulto passa a ler a lista do JSON do script e a mudar de página.
- Correção: na página de um filme ou episódio só vale o player DA página; carrosséis, destaques e semelhantes não entram mais (antes podia tocar outro título).
- Melhoria: busca do MangaDash reaproveita os cookies do navegador do app, usa o navegador invisível se o site recusar a requisição simples, e aceita títulos parecidos (metade das palavras).
- Melhoria: problemas de listas curtas e do MangaDash sobem para a nuvem com detalhes para análise.

Aniteca 0.24.0

- Novo: catálogo com 2.081 sites lido dos repositórios do Aniyomi (animes) e do Mihon/keiyoushi (mangás), com tipo, +18 e o TEMA de cada site (Madara, MangaThemesia, galerias de miniaturas etc.).
- Novo: a busca de cada tema segue o que as extensões usam: Madara (?s=&post_type=wp-manga), MangaThemesia (/manga/?title=), galerias (/search/?q=) e outros 8 temas; os resultados usam os seletores do tema.
- Novo: sites Madara carregam a lista de capítulos por AJAX; o app agora pede a lista ao servidor como a extensão faz (antes aparecia sem capítulos). Sites MangaThemesia têm as páginas lidas do script do leitor.
- Novo: erros e anomalias (busca sem resultado, página sem capítulos, falha de rede) sobem para a sua nuvem (tabela app_errors, só você lê) para a causa poder ser analisada. Sem senha, sem cookie, sem conteúdo.

Aniteca 0.23.0

- Novo: intérprete de conteúdo. Antes de procurar capítulos, páginas e imagens, o app descarta o que não é a obra: blocos e seções de "semelhantes", recomendados, populares, comentários, menus e compartilhar, e links de autor, tag e categoria.
- Correção: imagens de "carregando" (pontinhos, spinner) nunca contam como página ou capa; leitura de mais atributos de carregamento preguiçoso.
- Correção: listas de resultados pegam todos os cartões do mesmo molde da página, não só o maior bloco (antes paravam nos primeiros 12 em sites com várias seções).
- Correção: resultados de busca que são links de autor/tag/categoria saem da lista quando há obras de verdade.
- Novo: perfil de busca para um site de vídeos adulto e modo renderizado que rola a página para carregar o que carrega aos poucos.
- Melhoria: na primeira abertura, fontes repetidas e endereços corrompidos saem da lista de fontes (a biblioteca não é mexida).

Aniteca 0.22.1

- Novo: a foto de perfil agora vai para a nuvem. Os amigos veem a sua foto (no lugar do emoji) na lista de amizades e no perfil, e ao entrar em outro aparelho a foto volta sozinha. Remover a foto aqui também apaga da nuvem.
- Nuvem: rode o supabase_completo.sql de novo no Supabase (cria o espaço de fotos; só você envia e só você e seus amigos leem; máximo de 512 KB, JPEG).

Aniteca 0.22.0

- Novo: modo renderizado. Quando a leitura simples de uma página volta vazia (lista, episódios, capítulos ou imagens), o app abre a página num navegador invisível, espera o JavaScript montar o conteúdo e lê o resultado com as mesmas regras de antes. O resultado fica guardado por 5 minutos. Páginas com verificação de robô não são lidas desse modo.
- Segurança da nuvem: novo arquivo supabase_seguranca.sql (rodar uma vez no Supabase) que fecha o acesso de quem não está logado a tabelas e funções.

Aniteca 0.21.2

- Novo: busca própria para sites de mangá com pesquisa que o leitor genérico não entendia: usa o filtro do site quando existe e, se não, procura o título no catálogo inteiro (guardado por 15 minutos), com capas, +18 e "Ver mais".
- Melhoria: sites montados por JavaScript pesquisam direto pela barra do site, e os resultados usam os seletores do perfil do site quando se conhecem.
- Melhoria: na primeira abertura, fontes com perfil voltam ao modelo de busca certo.

Aniteca 0.21.1

- Correção: galerias que mostram só parte das páginas e dizem o total ("Pages: 36") agora vêm completas, sem depender de "View All".
- Correção: vídeo na Central não vira mais mangá: em fontes de um tipo só vale o tipo da fonte (ou do site conhecido), e títulos como "Episódio 5" / "Capítulo 5" confirmam o tipo.
- Correção: Imagens abrem a partir de 1 imagem (antes exigia várias) e baixam do mesmo jeito.
- Correção: a busca de sites de imagens passa para a próxima página mesmo quando o site não mostra o botão (Gelbooru, Danbooru e WordPress); fontes com perfil voltam ao modelo de busca certo na releitura.
- Novo: aviso de "Novo" também para obra com 1 episódio que ganhou o 2º, e a checagem de novidades repete a cada 2 horas (antes 6).

Aniteca 0.21.0

- Novo: o app lê os três repositórios de extensões do Aniyomi: todos os sites deles são reconhecidos como Anime (resolve links de animes lidos como mangá) e cada site conhecido tem o seu modelo de busca, seletores e paginação.
- Novo: motores próprios para sites montados por JavaScript (galerias e sites de imagens): busca por tag/artista/série, páginas "Ver mais" e leitura da imagem inteira, nunca da miniatura.
- Novo: Imagens (aba, busca, biblioteca, categorias e downloads) voltam, só para a conta liberada.
- Correção: recomendações da Central usam o tipo do que você viu (anime recomenda anime) e entram na biblioteca com o tipo certo.
- Melhoria: busca testa mais modelos de site (WordPress, Madara, DLE etc.) e galerias de miniaturas agora trocam "-300x200" e "12t.jpg" pela imagem inteira.
- Melhoria: ao abrir esta versão, a biblioteca é relida uma vez (tipo, +18, capas e novidades).

Aniteca 0.20.1

- Novo: animes com mais de uma temporada mostram uma divisória "Temporada 1", "Temporada 2"... na lista de episódios (nos dois temas); antes só a primeira temporada aparecia.
- Novo: em Notas e listas, "Testar conexão" e um resumo do que foi procurado/não reconhecido (com o último erro), e um passo a passo mais curto para entrar no MyAnimeList.
- Melhoria: o MyAnimeList volta a reconhecer obras mesmo quando o Client ID está errado (usa o Jikan), ignora "Animes Online" no fim do nome, tenta mais de uma busca por nome e procura de novo as obras que tinham ficado sem nota.

Da 0.20.0:
- Novo: Notas e listas (Ajustes e Perfil). Conecte o MyAnimeList (nota da comunidade, sua lista, enviar a sua nota) e o IMDb (série, episódios, crítica). O app reconhece a obra pelo nome e mostra a nota na capa, na busca e na tela da obra.

Da 0.19.11:
- Mangá: galerias que mostram só parte das páginas ("View More / View All") vêm completas; o app confere cada imagem e tenta de novo as que falharem.
- Mangá: a página renderizada sempre abre "View All / Ver tudo / Carregar mais" antes de ler.

Da 0.19.10:
- Downloads: cancelar (✕ ou "Cancelar tudo") cancela de vez; só baixa de novo se você mandar.
- Atualização: o app fecha para atualizar (sem reabrir sozinho e sem pedir "Exibir sobre outros apps").

Da 0.19.9:
- Aniteca Neo: a biblioteca tem só o 🔎 no topo; a barra de pesquisa abre ao tocar nele, como no tema Aniteca.

Da 0.19.8:
- Sites de galeria (como o HentaiFox): o título dos cards é o nome da obra (não "Doujinshi"/"Manga") e a galeria de miniaturas abre cada página e lê as imagens em alta resolução.

Da 0.19.7:
- Amizades: a tela pede o apelido primeiro (sem ele os amigos não te achavam e o pedido não chegava).

Da 0.19.6:
- Mangá: o leitor pega a maior versão de cada página (antes pegava a miniatura, ilegível); se a página da obra só tem a capa, o app entra na lista de capítulos.
- Anime: o app toca sozinho na proteção invisível do "primeiro clique" por cima do player e tenta de novo até o vídeo abrir.

Da 0.19.5:
- Correções internas.

Da 0.19.4:

- Correções internas.

Da 0.19.3:
- Busca dentro de uma fonte: o texto da barra e o tipo (Anime/Mangá) ficam guardados, então trocar de aba e voltar não tira você da tela da fonte; lá dentro a barra busca só naquela fonte até você tocar em Voltar.
- Downloads: as capas e miniaturas voltaram; sem capa do site, o app usa um quadro do vídeo baixado.

Da 0.19.2:

- Melhorias internas.

Da 0.19.0:

- Busca dentro de uma fonte (como no Aniyomi): ao abrir os resultados de um link, a barra de pesquisa busca só nele e você continua naquela tela até tocar em Voltar. Ao voltar, a busca geral de antes reaparece.

Da 0.18.2:

- Versão nova, mais leve: o pacote do app ficou menor e a compilação foi ajustada.

Da 0.18.0:

- Amizades (Ajustes → Amizades): buscar por apelido ou e-mail, solicitações recebidas e enviadas, aceitar ou recusar, lista de amigos e perfil com favoritos e botão de adicionar à biblioteca.
- Notificações de solicitação recebida, aceita ou recusada.
- Central com as abas "Para você" e "Amizades".
- Capas automáticas para itens sem imagem; etiqueta "Obsoleto" quando o link não responde mais.
- Cancelar um download na lista cancela de vez.

Da 0.17.2:

- "Esqueci a senha" por e-mail: o e-mail traz um link que abre o próprio app para escolher a senha nova (sem digitar código).

Da 0.17.1:

- Copiar SQL da nuvem: traz no começo o aviso do passo do e-mail com código ("Esqueci a senha").

Da 0.17.0:

- "Esqueci a senha" na tela de entrada e nos Ajustes: com o e-mail da conta, o celular confirma com a digital (ou o bloqueio de tela) e libera a troca; em um celular novo, o app manda um código por e-mail.
- Botão de olho nos campos de senha para mostrar ou ocultar.
- Criar conta e trocar a senha pedem a senha duas vezes.

Da 0.16.9:

- Atualização: depois de instalar, o app reabre sozinho (liberando "Exibir sobre outros apps" uma vez); sem isso, reabre pela notificação.
- Downloads incompletos ficam na lista de downloads, esperando, para continuar de onde pararam.
- Vídeo: voltar (do celular ou do player) volta para a página anterior; sem botão de tela cheia (já abre em tela cheia); o cadeado só trava a rotação.

Da 0.16.8:

- Biblioteca: segurar um grupo seleciona todos os itens dele, para trocar a categoria ou excluir o grupo de uma vez.
- Baixar uma série da biblioteca não cria mais itens soltos: os episódios ficam dentro dela (os já criados foram colocados dentro da série). Remover a série apaga também os episódios baixados.
- Mangás com capítulos chamados "Issue N" ou "Edição N" aparecem como lista de capítulos.

Da 0.16.7:

- Baixar vídeo: só pergunta a qualidade quando a página oferece mais de uma, e mostra só as que existem; se só tem uma, baixa direto.
- Sites com vários players: o app lê players de JavaScript (inclusive empacotados), vídeos do Blogger e iframes de carregamento preguiçoso, e ignora o vídeo de fundo do player.

Da 0.16.6:

- Download de vídeo: reconhece links de download com código de acesso no fim do endereço (arquivo.mp4/?token=...), que antes eram cortados e davam erro 403.
- Download de vídeo: lê a qualidade dos botões de download da página (480p, 720p, 1080p...).
- Se o servidor principal recusar (403/404), tenta o mesmo vídeo em outro player/servidor da página.
- O aviso de erro de download diz de qual servidor veio a recusa.

Da 0.16.5:

- Download de vídeo com anúncio na frente do player: o app abre a página como o player (espera, fecha o anúncio, clica no player) e só então baixa.
- Erro 403: o download repete os cabeçalhos do navegador, não manda cookie de login para CDN de terceiros e tenta mais jeitos antes de desistir.

Da 0.16.4:
- Fila de downloads (1 por vez, do mais leve ao mais pesado) com tela em Ajustes → Downloads: pausar/retomar, trocar a ordem e cancelar.
- Download de vídeo acha o vídeo como o player faz (inclusive abrindo um navegador invisível e clicando no player); séries viram um download por episódio/capítulo.
- Categorias: arraste pela alça ☰ para mudar a ordem.

Da 0.16.3:
- Bloqueador de anúncios em todo acesso à web do app (busca, páginas, miniaturas, downloads e navegadores internos). Interruptor em Ajustes, ligado por padrão; a lista de servidores de anúncio se atualiza sozinha uma vez por semana.
- Busca sem resultados que são anúncio; capítulos e páginas de mangá sem blocos de anúncio.

Da 0.16.2:
- Mangá: abre "Ver mais" / "Ver tudo" / "Carregar mais" e junta todos os capítulos numa lista, como nos episódios do anime (também com capítulos de nome livre).
- Downloads: corrigido o erro 403 (tenta outros jeitos de pedir o arquivo e lembra o que funcionou); vídeo usa o Referer certo do player; se não acha o vídeo, procura de novo e no navegador interno. Vários downloads: 2 por vez, largada escalonada.
- Player: tudo branco e sem fundo colorido (cadeado e pausar), escurecimento preto com o nome do vídeo.

Da 0.16.1:
- Importar do Aniyomi: agora lê também a parte de animes do backup (antes só entravam os mangás). O app mostra quantos mangás e animes achou no arquivo.
- Nomes: "Quadrinho" virou "Mangá" e "Vídeo" virou "Anime" nos dois temas.

Da 0.16.0:
- Fontes: um mesmo link pode ter mais de um tipo ao mesmo tempo (Anime e Mangá).
- Imagens: a parte de Imagens foi removida do app, junto com o conteúdo que existia nela.
- Biblioteca: as abas "Favoritos" e "Sem categoria" só aparecem quando existe algo nelas.
